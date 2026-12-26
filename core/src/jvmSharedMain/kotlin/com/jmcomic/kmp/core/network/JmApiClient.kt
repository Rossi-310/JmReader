package com.jmcomic.kmp.core.network

import com.jmcomic.kmp.core.crypto.JmCrypto
import com.jmcomic.kmp.core.model.*
import com.jmcomic.kmp.core.util.JmTextParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.*
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.max

class JmApiClient(
    val domainManager: JmDomainManager = JmDomainManager(),
    initialSettings: AppSettings = AppSettings(),
    private val onSessionUpdated: (cookies: Map<String, String>, userId: String, jwtToken: String, profile: UserProfile?) -> Unit = { _, _, _, _ -> },
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val initMutex = Mutex()
    private val reLoginMutex = Mutex()
    private val scrambleCache = ConcurrentHashMap<String, Int>()
    private val albumDetailCache = ConcurrentHashMap<String, AlbumDetail>()

    @Volatile
    private var appVersion: String = JmConstants.DEFAULT_APP_VERSION

    @Volatile
    private var autoUpdateDomains: Boolean = initialSettings.autoUpdateApiDomains

    @Volatile
    private var hasInitialized: Boolean = false

    @Volatile
    private var fixedTs: Long? = null

    @Volatile
    private var cookies: MutableMap<String, String> = ConcurrentHashMap(initialSettings.savedCookies)

    @Volatile
    private var savedUsername: String = initialSettings.savedUsername

    @Volatile
    private var savedPassword: String = initialSettings.savedPassword

    @Volatile
    private var userId: String = initialSettings.savedUserId

    @Volatile
    private var jwtToken: String = initialSettings.savedJwtToken

    @Volatile
    private var currentProxy: ProxyConfig = initialSettings.proxy

    @Volatile
    private var httpClient: OkHttpClient = buildHttpClient(initialSettings.proxy)

    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC)

    init {
        if (initialSettings.customApiDomains.isNotEmpty()) {
            val merged = (initialSettings.customApiDomains + domainManager.apiDomainSnapshot()).distinct()
            domainManager.replaceApiDomains(merged)
        }
        if (initialSettings.customImageDomains.isNotEmpty()) {
            val merged = (initialSettings.customImageDomains + domainManager.imageDomainSnapshot()).distinct()
            domainManager.replaceImageDomains(merged)
        }
    }

    fun getOkHttpClient(): OkHttpClient = httpClient

    internal fun overrideHttpClientForTest(client: OkHttpClient, markInitialized: Boolean = true) {
        httpClient = client
        if (markInitialized) {
            hasInitialized = true
            autoUpdateDomains = false
        }
    }

    fun currentAppVersion(): String = appVersion

    fun isLoggedIn(): Boolean = cookies.containsKey("AVS") && cookies["AVS"].orEmpty().isNotBlank()

    fun currentUserId(): String = userId

    fun currentProxyConfig(): ProxyConfig = currentProxy

    fun updateSettings(settings: AppSettings) {
        autoUpdateDomains = settings.autoUpdateApiDomains
        if (settings.proxy != currentProxy) {
            val oldClient = httpClient
            currentProxy = settings.proxy
            httpClient = buildHttpClient(settings.proxy)
            runCatching { oldClient.connectionPool.evictAll() }
            domainManager.resetFailureCounts()
            if (cookies.isEmpty()) {
                hasInitialized = false
            }
        }
        savedUsername = settings.savedUsername
        savedPassword = settings.savedPassword
        if (settings.customApiDomains.isNotEmpty()) {
            val merged = (settings.customApiDomains + JmConstants.DEFAULT_API_DOMAINS).distinct()
            domainManager.replaceApiDomains(merged)
        }
        if (settings.customImageDomains.isNotEmpty()) {
            val merged = (settings.customImageDomains + JmConstants.DEFAULT_IMAGE_DOMAINS).distinct()
            domainManager.replaceImageDomains(merged)
        }
    }

    fun clearSession() {
        cookies.clear()
        userId = ""
        jwtToken = ""
        onSessionUpdated(emptyMap(), "", "", null)
    }

    fun restoreSession(
        username: String,
        password: String,
        savedCookies: Map<String, String>,
        savedUserId: String,
        savedJwt: String,
    ) {
        savedUsername = username
        savedPassword = password
        cookies = ConcurrentHashMap(savedCookies)
        userId = savedUserId
        jwtToken = savedJwt
    }

    private fun buildHttpClient(proxyConfig: ProxyConfig): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
            .dispatcher(Dispatcher().apply {
                maxRequests = 48
                maxRequestsPerHost = 12
            })

        when (proxyConfig.mode) {
            ProxyMode.NONE -> builder.proxy(Proxy.NO_PROXY)
            ProxyMode.SYSTEM -> Unit // 使用平台默认 ProxySelector，自动跟随 Android/Windows 系统代理
            ProxyMode.HTTP -> {
                val proxy = if (proxyConfig.host.isNotBlank() && proxyConfig.port in 1..65535) {
                    Proxy(Proxy.Type.HTTP, InetSocketAddress(proxyConfig.host.trim(), proxyConfig.port))
                } else Proxy.NO_PROXY
                builder.proxy(proxy)
            }
            ProxyMode.SOCKS5 -> {
                val proxy = if (proxyConfig.host.isNotBlank() && proxyConfig.port in 1..65535) {
                    Proxy(Proxy.Type.SOCKS, InetSocketAddress(proxyConfig.host.trim(), proxyConfig.port))
                } else Proxy.NO_PROXY
                builder.proxy(proxy)
            }
        }
        return builder.build()
    }

    suspend fun ensureInitialized(forceRefreshDomains: Boolean = false) {
        if (hasInitialized && !forceRefreshDomains) return
        initMutex.withLock {
            if (hasInitialized && !forceRefreshDomains) return
            if (autoUpdateDomains || forceRefreshDomains) {
                refreshApiDomainsFromServers()
            }
            if (cookies.isEmpty()) {
                runCatching { fetchSettingInternal() }
            }
            hasInitialized = true
        }
    }

    suspend fun refreshApiDomainsFromServers(): List<String> = withContext(Dispatchers.IO) {
        for (url in JmConstants.DOMAIN_SERVER_URLS) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", JmConstants.USER_AGENT_APP)
                    .build()
                val rawText = httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    resp.body.string()
                }
                val domains = JmCrypto.decryptDomainServerPayload(rawText)
                if (domains.isNotEmpty()) {
                    domainManager.replaceApiDomains(domains)
                    return@withContext domains
                }
            } catch (_: Exception) {
                // 尝试下一个域名服
            }
        }
        domainManager.apiDomainSnapshot()
    }

    suspend fun pingAllApiDomains(): List<DomainPingResult> = coroutineScope {
        domainManager.apiDomainSnapshot().map { domain ->
            async { domainManager.pingDomain(httpClient, domain, isImage = false) }
        }.map { it.await() }
    }

    suspend fun pingAllImageDomains(): List<DomainPingResult> = coroutineScope {
        domainManager.imageDomainSnapshot().map { domain ->
            async { domainManager.pingDomain(httpClient, domain, isImage = true) }
        }.map { it.await() }
    }

    private suspend fun fetchSettingInternal(): JsonElement? {
        val resp = requestApiRaw(
            path = "/setting",
            method = "GET",
            retryTimes = 2,
            allowReLogin = false,
        )
        captureCookies(resp.setCookies)
        val data = resp.decodedElement as? JsonObject
        if (data != null) {
            val imgHost = data.str("img_host")
            if (imgHost.isNotBlank()) {
                domainManager.prependImageDomain(imgHost)
            }
            val remoteVer = data.str("jm3_version")
            if (remoteVer.isNotBlank() && compareVersions(remoteVer, appVersion) > 0) {
                appVersion = remoteVer
            }
        }
        return resp.decodedElement
    }

    suspend fun refreshSetting(): JsonElement? {
        ensureInitialized()
        return fetchSettingInternal()
    }

    // ==================== 发现与搜索 ====================

    suspend fun latest(page: Int = 1): PagedResult<AlbumSummary> {
        ensureInitialized()
        val safePage = max(1, page)
        val resp = requestApiRaw(
            path = "/latest",
            queryParams = mapOf("page" to (safePage - 1).toString()),
        )
        val arr = resp.decodedElement as? JsonArray ?: JsonArray(emptyList())
        val items = parseAlbumSummaryList(arr)
        return PagedResult(items = items, total = 0, page = safePage, pageSize = max(items.size, 20))
    }

    suspend fun randomRecommend(): List<AlbumSummary> {
        ensureInitialized()
        val resp = requestApiRaw(path = "/random_recommend")
        val arr = resp.decodedElement as? JsonArray ?: return emptyList()
        return parseAlbumSummaryList(arr)
    }

    suspend fun hotTags(): List<String> {
        ensureInitialized()
        val resp = requestApiRaw(path = "/hot_tags")
        val arr = resp.decodedElement as? JsonArray ?: return emptyList()
        return arr.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }.filter { it.isNotBlank() }
    }

    suspend fun search(
        query: String,
        page: Int = 1,
        mainTag: Int = 0,
        orderBy: JmOrderBy = JmOrderBy.LATEST,
        time: JmTimeRange = JmTimeRange.ALL,
        year: Int? = null,
        month: Int? = null,
    ): PagedResult<AlbumSummary> {
        ensureInitialized()
        val safePage = max(1, page)
        val params = buildMap {
            put("main_tag", mainTag.toString())
            put("search_query", query)
            put("page", safePage.toString())
            put("o", orderBy.apiValue)
            put("t", time.apiValue)
            if (year != null) put("y", year.toString())
            if (month != null) put("m", month.toString())
        }
        val resp = requestApiRaw(path = "/search", queryParams = params)
        val obj = (resp.decodedElement as? JsonObject) ?: return PagedResult(emptyList(), 0, safePage, JmConstants.PAGE_SIZE_SEARCH)

        val redirectAid = obj.str("redirect_aid")
        if (redirectAid.isNotBlank()) {
            val album = getAlbumDetail(redirectAid)
            val summary = AlbumSummary(
                id = album.id,
                name = album.name,
                author = album.primaryAuthor,
                description = album.description,
                tags = album.tags,
            )
            return PagedResult(listOf(summary), 1, safePage, JmConstants.PAGE_SIZE_SEARCH)
        }

        val total = obj.int("total", 0)
        val contentArr = obj["content"] as? JsonArray ?: JsonArray(emptyList())
        return PagedResult(
            items = parseAlbumSummaryList(contentArr),
            total = total,
            page = safePage,
            pageSize = JmConstants.PAGE_SIZE_SEARCH,
        )
    }

    suspend fun categoriesFilter(
        page: Int = 1,
        category: String = JmCategory.ALL.apiValue,
        subCategory: String? = null,
        orderBy: JmOrderBy = JmOrderBy.VIEW,
        time: JmTimeRange = JmTimeRange.ALL,
    ): PagedResult<AlbumSummary> {
        ensureInitialized()
        val safePage = max(1, page)
        val o = if (orderBy.apiValue.contains('_')) {
            orderBy.apiValue
        } else if (time != JmTimeRange.ALL) {
            "${orderBy.apiValue}_${time.apiValue}"
        } else {
            orderBy.apiValue
        }
        val effectiveCategory = if (!subCategory.isNullOrBlank() && category.isNotBlank() && category != JmCategory.ALL.apiValue) {
            "${category}_${subCategory}"
        } else {
            category.ifBlank { JmCategory.ALL.apiValue }
        }
        val resp = requestApiRaw(
            path = "/categories/filter",
            queryParams = mapOf(
                "page" to safePage.toString(),
                "order" to "",
                "c" to effectiveCategory,
                "o" to o,
            ),
        )
        val obj = (resp.decodedElement as? JsonObject) ?: return PagedResult(emptyList(), 0, safePage, JmConstants.PAGE_SIZE_SEARCH)
        val total = obj.int("total", 0)
        val contentArr = obj["content"] as? JsonArray ?: JsonArray(emptyList())
        return PagedResult(
            items = parseAlbumSummaryList(contentArr),
            total = total,
            page = safePage,
            pageSize = JmConstants.PAGE_SIZE_SEARCH,
        )
    }

    suspend fun getWeekMetadata(): WeekMetadata {
        ensureInitialized()
        val resp = requestApiRaw(path = "/week")
        val obj = (resp.decodedElement as? JsonObject) ?: return WeekMetadata()
        val categories = (obj["categories"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("id")
            if (id.isBlank()) return@mapNotNull null
            WeekCategory(id = id, title = o.str("title"), time = o.str("time"))
        }
        val types = (obj["type"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("id")
            val title = o.str("title").trim()
            if (id.isBlank() || id == "hanman" || title.isBlank()) return@mapNotNull null
            WeekTypeItem(id = id, title = title)
        }
        return WeekMetadata(categories = categories, types = types)
    }

    suspend fun weekFilter(
        categoryId: String,
        weekType: String = JmWeekType.MANGA.apiValue,
        page: Int = 1,
    ): PagedResult<AlbumSummary> {
        ensureInitialized()
        val safePage = max(1, page)
        val resp = requestApiRaw(
            path = "/week/filter",
            queryParams = mapOf(
                "id" to categoryId.trim(),
                "type" to weekType,
                "page" to safePage.toString(),
            ),
        )
        val obj = (resp.decodedElement as? JsonObject) ?: return PagedResult(emptyList(), 0, safePage, JmConstants.PAGE_SIZE_WEEK)
        val total = obj.int("total", 0)
        val listArr = obj["list"] as? JsonArray ?: JsonArray(emptyList())
        return PagedResult(
            items = parseAlbumSummaryList(listArr),
            total = total,
            page = safePage,
            pageSize = JmConstants.PAGE_SIZE_WEEK,
        )
    }

    suspend fun serialization(
        date: String = "0",
        serType: String = JmSerializationType.ALL.apiValue,
        page: Int = 1,
    ): PagedResult<AlbumSummary> {
        ensureInitialized()
        val safePage = max(1, page)
        val resp = requestApiRaw(
            path = "/serialization",
            queryParams = mapOf(
                "type" to serType,
                "date" to date,
                "page" to safePage.toString(),
            ),
        )
        val el = resp.decodedElement
        if (el == null || (el is JsonArray && el.isEmpty())) {
            return PagedResult(emptyList(), 0, safePage, JmConstants.PAGE_SIZE_SERIALIZATION)
        }
        val obj = el as? JsonObject ?: return PagedResult(emptyList(), 0, safePage, JmConstants.PAGE_SIZE_SERIALIZATION)
        if (obj.str("error") == JmConstants.API_SERIALIZATION_NO_DATA) {
            return PagedResult(emptyList(), 0, safePage, JmConstants.PAGE_SIZE_SERIALIZATION)
        }
        val listArr = obj["list"] as? JsonArray ?: JsonArray(emptyList())
        val items = parseAlbumSummaryList(listArr)
        val total = if (items.isNotEmpty()) obj.int("total", items.size) else 0
        return PagedResult(
            items = items,
            total = total,
            page = safePage,
            pageSize = JmConstants.PAGE_SIZE_SERIALIZATION,
        )
    }

    // ==================== 详情与评论 ====================

    suspend fun getAlbumDetail(
        albumId: String,
        allowRedirect: Boolean = true,
        useCache: Boolean = true,
    ): AlbumDetail {
        ensureInitialized()
        val id = JmTextParser.parseJmId(albumId) ?: throw JmException("无法解析 JM 车号: $albumId")
        if (useCache) {
            albumDetailCache[id]?.let { return it }
        }
        val resp = requestApiRaw(
            path = "/album",
            queryParams = mapOf("id" to id),
            retryTimes = max(3, domainManager.apiDomainSnapshot().size - 1).coerceAtMost(5),
        )
        val obj = (resp.decodedElement as? JsonObject) ?: throw JmAlbumMissingException(id)
        val name = obj.str("name")
        if (name.isBlank()) throw JmAlbumMissingException(id)

        val seriesId = obj.str("series_id", "0")
        if (allowRedirect && seriesId.isNotBlank() && seriesId != "0" && seriesId != id) {
            return getAlbumDetail(seriesId, allowRedirect = false, useCache = useCache)
        }

        val rawSeries = (obj["series"] as? JsonArray).orEmpty().mapNotNull { el ->
            val ch = el as? JsonObject ?: return@mapNotNull null
            val cid = ch.str("id")
            if (cid.isBlank()) return@mapNotNull null
            ChapterSummary(
                id = cid,
                index = ch.int("sort", 1),
                name = ch.str("name"),
            )
        }

        val chapters = if (rawSeries.isEmpty()) {
            listOf(ChapterSummary(id = id, index = 1, name = name))
        } else {
            rawSeries.sortedBy { it.index }.distinctBy { it.index }
        }

        val pubDate = obj.str("addtime").toLongOrNull()?.let {
            runCatching { dateFormatter.format(Instant.ofEpochSecond(it)) }.getOrDefault("")
        }.orEmpty()

        val related = (obj["related_list"] as? JsonArray)?.let { parseAlbumSummaryList(it) }.orEmpty()

        val detail = AlbumDetail(
            id = obj.str("id", id),
            seriesId = seriesId,
            name = name.trim(),
            description = obj.str("description").trim(),
            authors = obj.strList("author"),
            tags = obj.strList("tags"),
            works = obj.strList("works"),
            actors = obj.strList("actors"),
            pageCount = obj.int("total_photos", 0),
            pubDate = pubDate,
            views = obj.str("total_views", "0"),
            likes = obj.str("likes", "0"),
            commentCount = obj.int("comment_total", 0),
            isFavorite = obj.bool("is_favorite"),
            isLiked = obj.bool("liked"),
            chapters = chapters,
            relatedAlbums = related,
        )
        albumDetailCache[detail.id] = detail
        albumDetailCache[id] = detail
        return detail
    }

    suspend fun getChapterDetail(photoId: String): ChapterDetail = coroutineScope {
        ensureInitialized()
        val pid = JmTextParser.parseJmId(photoId) ?: throw JmException("无法解析章节 ID: $photoId")

        val chapterDeferred = async {
            requestApiRaw(
                path = "/chapter",
                queryParams = mapOf("id" to pid),
                retryTimes = max(3, domainManager.apiDomainSnapshot().size - 1).coerceAtMost(5),
            )
        }
        val scrambleDeferred = async {
            getScrambleId(pid)
        }

        val resp = chapterDeferred.await()
        val scrambleId = scrambleDeferred.await()
        val obj = (resp.decodedElement as? JsonObject) ?: throw JmAlbumMissingException(pid)
        val name = obj.str("name")
        if (name.isBlank()) throw JmAlbumMissingException(pid)

        val imagesArr = obj["images"] as? JsonArray ?: JsonArray(emptyList())
        val images = imagesArr.mapIndexedNotNull { idx, el ->
            val fileName = runCatching { el.jsonPrimitive.content }.getOrNull()?.trim()
            if (fileName.isNullOrBlank()) null else PageImageRef(index = idx + 1, fileName = fileName)
        }

        val seriesIdRaw = obj.str("series_id", "0")
        val albumId = if (seriesIdRaw == "0" || seriesIdRaw.isBlank()) pid else seriesIdRaw

        var sort = 1
        val seriesArr = obj["series"] as? JsonArray
        if (seriesArr != null) {
            for (el in seriesArr) {
                val ch = el as? JsonObject ?: continue
                if (ch.str("id") == pid) {
                    sort = ch.int("sort", 1)
                    break
                }
            }
        }
        if (seriesIdRaw == "0" && sort == 2) sort = 1

        val tagsRaw = obj.str("tags")
        val tags = if (tagsRaw.isBlank()) emptyList() else tagsRaw.split(Regex("""\s+""")).filter { it.isNotBlank() }

        ChapterDetail(
            id = obj.str("id", pid),
            albumId = albumId,
            name = name.trim(),
            sort = sort,
            scrambleId = scrambleId,
            tags = tags,
            images = images,
        )
    }

    suspend fun getScrambleId(photoId: String): Int {
        scrambleCache[photoId]?.let { return it }
        ensureInitialized()
        val ts = System.currentTimeMillis() / 1000L
        val raw = runCatching {
            requestRawText(
                path = "/chapter_view_template",
                method = "GET",
                queryParams = mapOf(
                    "id" to photoId,
                    "mode" to "vertical",
                    "page" to "0",
                    "app_img_shunt" to "1",
                    "express" to "off",
                    "v" to ts.toString(),
                ),
                tokenSecret = JmConstants.APP_TOKEN_SECRET_2,
                useFixedTs = false,
                retryTimes = 3,
                validateJson = false,
            ).body
        }.getOrDefault("")
        val parsed = JmTextParser.extractScrambleId(raw) ?: JmConstants.SCRAMBLE_220980
        scrambleCache[photoId] = parsed
        return parsed
    }

    suspend fun getComments(albumId: String, page: Int = 1): PagedResult<CommentItem> {
        ensureInitialized()
        val aid = JmTextParser.parseJmId(albumId) ?: throw JmException("无法解析 JM 车号: $albumId")
        val safePage = max(1, page)
        val resp = requestApiRaw(
            path = "/forum",
            queryParams = mapOf(
                "mode" to "all",
                "aid" to aid,
                "page" to safePage.toString(),
            ),
        )
        val obj = (resp.decodedElement as? JsonObject) ?: return PagedResult(emptyList(), 0, safePage, 10)
        val total = obj.int("total", 0)
        val list = (obj["list"] as? JsonArray).orEmpty().mapNotNull { parseComment(it) }
        return PagedResult(items = list, total = total, page = safePage, pageSize = 10)
    }

    suspend fun postComment(albumId: String, comment: String, parentCommentId: String? = null): String {
        ensureInitialized()
        val aid = JmTextParser.parseJmId(albumId) ?: throw JmException("无法解析 JM 车号: $albumId")
        val form = buildMap {
            put("aid", aid)
            put("comment", comment)
            if (!parentCommentId.isNullOrBlank()) put("comment_id", parentCommentId)
        }
        val resp = requestApiRaw(
            path = "/comment",
            method = "POST",
            formBody = form,
            retryTimes = 0,
        )
        val obj = (resp.decodedElement as? JsonObject) ?: throw JmException("发表评论响应异常")
        requireStatusOk(obj)
        return obj.str("msg", "评论发表成功")
    }

    // ==================== 账号、收藏、历史、追更与签到 ====================

    suspend fun login(username: String, password: String): UserProfile {
        ensureInitialized()
        val cleanCookies = cookies.filterKeys { it != "AVS" }
        val resp = requestApiRaw(
            path = "/login",
            method = "POST",
            formBody = mapOf("username" to username, "password" to password),
            overrideCookies = cleanCookies,
            retryTimes = 1,
            allowReLogin = false,
            includeAuthBearer = false,
        )
        val obj = (resp.decodedElement as? JsonObject) ?: throw JmException("登录响应异常")
        val avs = obj.str("s")
        if (avs.isBlank()) {
            throw JmException(obj.str("msg").ifBlank { "登录失败：未返回有效会话" })
        }
        val merged = LinkedHashMap<String, String>(cleanCookies)
        merged.putAll(resp.setCookies)
        merged["AVS"] = avs
        cookies = ConcurrentHashMap(merged)
        savedUsername = username
        savedPassword = password
        userId = obj.str("uid")
        jwtToken = obj.str("jwttoken")

        val profile = UserProfile(
            uid = userId,
            username = obj.str("username", username),
            email = obj.str("email"),
            level = obj.int("level", 0),
            levelName = obj.str("level_name"),
            exp = obj.str("exp", "0"),
            expPercent = obj.int("expPercent", 0),
            coin = obj.int("coin", 0),
            favoritesCount = obj.int("album_favorites", 0),
            favoritesMax = obj.int("album_favorites_max", 0),
            avatarUrl = obj.str("photo"),
        )
        onSessionUpdated(merged.toMap(), userId, jwtToken, profile)
        return profile
    }

    suspend fun getFavorites(
        page: Int = 1,
        folderId: String = "0",
        orderBy: JmFavoriteOrder = JmFavoriteOrder.FAVORITE_TIME,
    ): FavoritePageResult {
        ensureInitialized()
        val safePage = max(1, page)
        val resp = requestApiRaw(
            path = "/favorite",
            queryParams = mapOf(
                "page" to safePage.toString(),
                "folder_id" to folderId,
                "o" to orderBy.apiValue,
            ),
        )
        val obj = (resp.decodedElement as? JsonObject) ?: return FavoritePageResult(emptyList(), emptyList(), 0, safePage)
        val items = (obj["list"] as? JsonArray)?.let { parseAlbumSummaryList(it) }.orEmpty()
        val folders = (obj["folder_list"] as? JsonArray).orEmpty().mapNotNull { el ->
            val fo = el as? JsonObject ?: return@mapNotNull null
            val fid = fo.str("FID").ifBlank { fo.str("0") }
            val name = fo.str("name").ifBlank { fo.str("2") }
            if (fid.isBlank()) null else FavoriteFolder(fid = fid, name = name, uid = fo.str("UID"))
        }
        return FavoritePageResult(
            items = items,
            folders = folders,
            total = obj.int("total", items.size),
            page = safePage,
        )
    }

    suspend fun toggleFavorite(albumId: String): Pair<Boolean, String> {
        ensureInitialized()
        val aid = JmTextParser.parseJmId(albumId) ?: throw JmException("无法解析 JM 车号: $albumId")
        val resp = requestApiRaw(
            path = "/favorite",
            method = "POST",
            formBody = mapOf("aid" to aid),
            retryTimes = 0,
        )
        val obj = (resp.decodedElement as? JsonObject) ?: throw JmException("收藏操作响应异常")
        requireStatusOk(obj)
        val type = obj.str("type")
        albumDetailCache[aid]?.let { cached ->
            albumDetailCache[aid] = cached.copy(isFavorite = type == "add")
        }
        return (type == "add") to obj.str("msg")
    }

    suspend fun addFavorite(albumId: String, folderId: String = "0"): String {
        val aid = JmTextParser.parseJmId(albumId) ?: throw JmException("无法解析 JM 车号: $albumId")
        val (added, msg) = toggleFavorite(aid)
        if (!added) {
            // 移动端是 toggle，若被反转成 remove，立即回滚
            runCatching { toggleFavorite(aid) }
            throw JmException("该本子已在收藏夹中")
        }
        if (folderId.isNotBlank() && folderId != "0") {
            moveFavoriteAlbum(aid, folderId)
        }
        return msg.ifBlank { "已加入收藏" }
    }

    suspend fun removeFavorite(albumId: String): String {
        val aid = JmTextParser.parseJmId(albumId) ?: throw JmException("无法解析 JM 车号: $albumId")
        val (added, msg) = toggleFavorite(aid)
        if (added) {
            runCatching { toggleFavorite(aid) }
            throw JmException("该本子尚未收藏")
        }
        return msg.ifBlank { "已取消收藏" }
    }

    suspend fun createFavoriteFolder(folderName: String): String {
        val resp = requestApiRaw(
            path = "/favorite_folder",
            method = "POST",
            formBody = mapOf("type" to "add", "folder_name" to folderName),
            retryTimes = 0,
        )
        val obj = (resp.decodedElement as? JsonObject) ?: throw JmException("新建收藏夹响应异常")
        requireStatusOk(obj)
        return obj.str("msg", "创建成功")
    }

    suspend fun renameFavoriteFolder(folderId: String, folderName: String): String {
        val resp = requestApiRaw(
            path = "/favorite_folder",
            method = "POST",
            formBody = mapOf("type" to "edit", "folder_id" to folderId, "folder_name" to folderName),
            retryTimes = 1,
        )
        val obj = (resp.decodedElement as? JsonObject) ?: throw JmException("重命名收藏夹响应异常")
        requireStatusOk(obj)
        return obj.str("msg", "修改成功")
    }

    suspend fun deleteFavoriteFolder(folderId: String): String {
        val resp = requestApiRaw(
            path = "/favorite_folder",
            method = "POST",
            formBody = mapOf("type" to "del", "folder_id" to folderId),
            retryTimes = 1,
        )
        val obj = (resp.decodedElement as? JsonObject) ?: throw JmException("删除收藏夹响应异常")
        requireStatusOk(obj)
        return obj.str("msg", "删除成功")
    }

    suspend fun moveFavoriteAlbum(albumId: String, folderId: String): String {
        val aid = JmTextParser.parseJmId(albumId) ?: throw JmException("无法解析 JM 车号: $albumId")
        val resp = requestApiRaw(
            path = "/favorite_folder",
            method = "POST",
            formBody = mapOf("type" to "move", "folder_id" to folderId, "aid" to aid),
            retryTimes = 1,
        )
        val obj = (resp.decodedElement as? JsonObject) ?: throw JmException("移动收藏夹响应异常")
        requireStatusOk(obj)
        return obj.str("msg", "移动成功")
    }

    suspend fun likeAlbum(albumId: String): String {
        ensureInitialized()
        val aid = JmTextParser.parseJmId(albumId) ?: throw JmException("无法解析 JM 车号: $albumId")
        val resp = requestApiRaw(
            path = "/like",
            method = "POST",
            formBody = mapOf("id" to aid),
            retryTimes = 0,
        )
        albumDetailCache[aid]?.let { albumDetailCache[aid] = it.copy(isLiked = true) }
        return checkUserAction(resp)
    }

    suspend fun getWatchList(page: Int = 1): PagedResult<AlbumSummary> {
        ensureInitialized()
        val safePage = max(1, page)
        val resp = requestApiRaw(
            path = "/watch_list",
            queryParams = mapOf("page" to safePage.toString()),
        )
        val el = resp.decodedElement
        val itemsArr = when (el) {
            is JsonArray -> el
            is JsonObject -> el["list"] as? JsonArray ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        val items = parseAlbumSummaryList(itemsArr)
        val total = (el as? JsonObject)?.int("total", items.size) ?: items.size
        return PagedResult(items, total, safePage, JmConstants.PAGE_SIZE_WATCH_LIST)
    }

    suspend fun deleteWatchList(albumId: String): String {
        ensureInitialized()
        val aid = JmTextParser.parseJmId(albumId) ?: throw JmException("无法解析 JM 车号: $albumId")
        val resp = requestApiRaw(
            path = "/watch_list",
            method = "POST",
            formBody = mapOf("id" to aid),
            retryTimes = 0,
        )
        return checkUserAction(resp)
    }

    suspend fun getTrackingList(page: Int = 1): PagedResult<AlbumSummary> {
        ensureInitialized()
        val safePage = max(1, page)
        val resp = requestApiRaw(
            path = "/album_tracking",
            method = "POST",
            formBody = mapOf("page" to safePage.toString()),
        )
        val el = resp.decodedElement
        val itemsArr = when (el) {
            is JsonArray -> el
            is JsonObject -> (el["item"] ?: el["list"] ?: el["content"]) as? JsonArray ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        val items = parseAlbumSummaryList(itemsArr)
        val total = (el as? JsonObject)?.let { o ->
            val tc = o.str("totalCnt").toIntOrNull()
            tc ?: o.int("total", items.size)
        } ?: items.size
        return PagedResult(items, total, safePage, JmConstants.PAGE_SIZE_TRACKING)
    }

    suspend fun toggleAlbumTracking(albumId: String): String {
        ensureInitialized()
        val aid = JmTextParser.parseJmId(albumId) ?: throw JmException("无法解析 JM 车号: $albumId")
        val resp = requestApiRaw(
            path = "/album_sertracking",
            method = "POST",
            formBody = mapOf("id" to aid),
            retryTimes = 0,
        )
        return checkUserAction(resp)
    }

    suspend fun getDailyInfo(uid: String? = null): DailyInfo {
        ensureInitialized()
        val targetUid = uid?.takeIf { it.isNotBlank() } ?: userId.takeIf { it.isNotBlank() }
            ?: throw JmAuthExpiredException("请先登录后再查看签到信息")
        val resp = requestApiRaw(
            path = "/daily",
            queryParams = mapOf("user_id" to targetUid),
        )
        val obj = (resp.decodedElement as? JsonObject) ?: return DailyInfo()
        return DailyInfo(
            dailyId = obj.str("daily_id"),
            signedDays = obj.int("total", 0),
            rawMessage = obj.str("msg"),
        )
    }

    suspend fun dailyCheckin(dailyId: String? = null): DailyCheckinResult {
        ensureInitialized()
        val targetUid = userId.takeIf { it.isNotBlank() }
            ?: throw JmAuthExpiredException("请先登录后再执行签到")
        val effectiveDailyId = dailyId?.takeIf { it.isNotBlank() } ?: getDailyInfo(targetUid).dailyId
        if (effectiveDailyId.isBlank()) {
            throw JmException("未能获取到今日签到活动 ID")
        }
        val resp = requestApiRaw(
            path = "/daily_chk",
            method = "POST",
            formBody = mapOf("user_id" to targetUid, "daily_id" to effectiveDailyId),
            retryTimes = 0,
        )
        val obj = (resp.decodedElement as? JsonObject) ?: throw JmException("签到响应异常")
        val msg = obj.str("msg")
        val already = JmConstants.DAILY_ALREADY_CHECKED_IN_KEYWORDS.any { it in msg }
        val ok = obj.str("status") == "ok" || JmConstants.API_DAILY_SUCCESS_KEYWORDS.any { it in msg }
        return when {
            already -> DailyCheckinResult(success = true, alreadyCheckedIn = true, message = msg.ifBlank { "今天已经签到过了" })
            ok -> DailyCheckinResult(success = true, alreadyCheckedIn = false, message = msg.ifBlank { "签到成功" })
            else -> throw JmException("签到失败: $msg")
        }
    }

    // ==================== 图片拉取 ====================

    suspend fun fetchCoverBytes(albumId: String, thumb: Boolean = true): ByteArray {
        val aid = JmTextParser.parseJmId(albumId) ?: albumId
        val primaryPath = if (thumb) "/media/albums/${aid}_3x4.jpg" else "/media/albums/$aid.jpg"
        return try {
            fetchImageByPath(primaryPath, retryTimes = 3)
        } catch (e: Exception) {
            if (thumb) {
                fetchImageByPath("/media/albums/$aid.jpg", retryTimes = 2)
            } else {
                throw e
            }
        }
    }

    suspend fun fetchChapterPageBytes(photoId: String, fileName: String): ByteArray {
        val path = "/media/photos/$photoId/$fileName"
        return fetchImageByPath(path, retryTimes = 5)
    }

    private suspend fun fetchImageByPath(path: String, retryTimes: Int): ByteArray = withContext(Dispatchers.IO) {
        val tried = mutableListOf<String>()
        var lastError: Throwable? = null
        val apiReferer = "https://${domainManager.pickBestApiDomain()}"

        for (attempt in 0..retryTimes) {
            val exclude = if (tried.size < domainManager.imageDomainSnapshot().size) tried.toSet() else emptySet()
            val domain = domainManager.pickBestImageDomain(exclude = exclude)
            tried.add(domain)
            val url = "https://$domain$path"
            try {
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", JmConstants.USER_AGENT_APP)
                    .header("Accept", JmConstants.ACCEPT_IMAGE)
                    .header("X-Requested-With", JmConstants.X_REQUESTED_WITH_APP)
                    .header("Referer", apiReferer)
                    .header("Accept-Language", JmConstants.ACCEPT_LANGUAGE)
                    .build()
                val bytes = httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("图片请求 HTTP ${resp.code}: $url")
                    val data = resp.body.bytes()
                    if (data.isEmpty()) throw IOException("图片响应为空: $url")
                    data
                }
                return@withContext bytes
            } catch (e: Exception) {
                domainManager.recordImageFailure(domain)
                lastError = e
            }
        }
        throw JmRetryExhaustedException(
            urlOrPath = path,
            triedDomains = tried.distinct(),
            message = "图片加载失败: $path",
            cause = lastError,
        )
    }

    // ==================== 底层签名、重试与自动续登 ====================

    private class EmptyNodeDataException(message: String) : IOException(message)

    private data class RawHttpResult(
        val statusCode: Int,
        val body: String,
        val setCookies: Map<String, String>,
    )

    private data class ApiResponseEnvelope(
        val outerJson: JsonObject,
        val decodedElement: JsonElement?,
        val setCookies: Map<String, String>,
    )

    private suspend fun requestApiRaw(
        path: String,
        method: String = "GET",
        queryParams: Map<String, String> = emptyMap(),
        formBody: Map<String, String> = emptyMap(),
        tokenSecret: String = JmConstants.APP_TOKEN_SECRET,
        useFixedTs: Boolean = path != "/setting",
        overrideCookies: Map<String, String>? = null,
        retryTimes: Int = 4,
        allowReLogin: Boolean = true,
        includeAuthBearer: Boolean = true,
    ): ApiResponseEnvelope {
        var didReLogin = false
        while (true) {
            val ts = resolveTimestamp(useFixedTs)
            val raw = requestRawText(
                path = path,
                method = method,
                queryParams = queryParams,
                formBody = formBody,
                tokenSecret = tokenSecret,
                fixedTsOverride = ts,
                useFixedTs = useFixedTs,
                overrideCookies = overrideCookies,
                retryTimes = retryTimes,
                validateJson = true,
                includeAuthBearer = includeAuthBearer,
            )
            val outer = parseOuterJsonObject(raw.body)
            val code = outer.int("code", raw.statusCode)
            if (isAuthExpired(raw.statusCode, outer, ts.toString())) {
                if (allowReLogin && !didReLogin && savedUsername.isNotBlank() && savedPassword.isNotBlank()) {
                    didReLogin = true
                    reLoginMutex.withLock {
                        login(savedUsername, savedPassword)
                    }
                    continue
                }
                throw JmAuthExpiredException(outer.str("errorMsg").ifBlank { "未登录或登录状态已失效" })
            }
            if (code != 200) {
                throw JmException(
                    message = outer.str("errorMsg").ifBlank { "JM API 返回错误码: $code ($path)" },
                    httpCode = code,
                )
            }
            val decoded = decodeEnvelopeData(outer["data"], ts.toString())
            return ApiResponseEnvelope(
                outerJson = outer,
                decodedElement = decoded,
                setCookies = raw.setCookies,
            )
        }
    }

    private suspend fun requestRawText(
        path: String,
        method: String = "GET",
        queryParams: Map<String, String> = emptyMap(),
        formBody: Map<String, String> = emptyMap(),
        tokenSecret: String = JmConstants.APP_TOKEN_SECRET,
        fixedTsOverride: Long? = null,
        useFixedTs: Boolean = true,
        overrideCookies: Map<String, String>? = null,
        retryTimes: Int = 4,
        validateJson: Boolean = true,
        includeAuthBearer: Boolean = true,
    ): RawHttpResult = withContext(Dispatchers.IO) {
        val tried = mutableListOf<String>()
        var lastError: Throwable? = null
        var allEmptyData = true
        var sawAnyError = false

        val ts = fixedTsOverride ?: resolveTimestamp(useFixedTs)
        val (token, tokenParam) = JmCrypto.tokenAndTokenParam(ts, appVersion, tokenSecret)
        val activeCookies = overrideCookies ?: cookies

        for (attempt in 0..retryTimes) {
            val exclude = if (tried.size < domainManager.apiDomainSnapshot().size) tried.toSet() else emptySet()
            val domain = domainManager.pickBestApiDomain(exclude = exclude)
            tried.add(domain)

            val urlBuilder = HttpUrl.Builder()
                .scheme("https")
                .host(domain)
                .encodedPath(path)
            queryParams.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

            val reqBuilder = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", JmConstants.USER_AGENT_APP)
                .header("token", token)
                .header("tokenparam", tokenParam)

            if (activeCookies.isNotEmpty()) {
                val cookieHeader = activeCookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                reqBuilder.header("Cookie", cookieHeader)
            }
            if (includeAuthBearer && jwtToken.isNotBlank() && path != "/login") {
                reqBuilder.header("Authorization", "Bearer $jwtToken")
            }

            if (method.equals("POST", ignoreCase = true)) {
                val fb = FormBody.Builder()
                formBody.forEach { (k, v) -> fb.add(k, v) }
                reqBuilder.post(fb.build())
            } else {
                reqBuilder.get()
            }

            try {
                val result = httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    val bodyStr = resp.body.string()
                    val setCookies = parseSetCookies(resp.headers.values("Set-Cookie"))
                    if (resp.code >= 500) {
                        throw IOException("服务端异常 HTTP ${resp.code}: $domain$path")
                    }
                    if (validateJson) {
                        val outer = parseOuterJsonObject(bodyStr)
                        // 对 /album、/chapter、/setting 的空数据或脏镜像响应（如 {"code":200,"data":[]}）触发切域名重试
                        if (outer.int("code", resp.code) == 200 && (path == "/album" || path == "/chapter" || path == "/setting")) {
                            val decoded = runCatching {
                                decodeEnvelopeData(outer["data"], ts.toString())
                            }.getOrNull() as? JsonObject
                            if (decoded == null) {
                                throw EmptyNodeDataException("节点 $domain 返回空数据: $path")
                            }
                            if (path == "/album" && decoded.str("name").isBlank()) {
                                throw EmptyNodeDataException("节点 $domain 返回空本子详情: $path")
                            }
                            if (path == "/chapter" && (decoded.str("name").isBlank() || (decoded["images"] as? JsonArray).isNullOrEmpty())) {
                                throw EmptyNodeDataException("节点 $domain 返回不完整章节数据: $path")
                            }
                        }
                    }
                    RawHttpResult(resp.code, bodyStr, setCookies)
                }
                return@withContext result
            } catch (e: Exception) {
                sawAnyError = true
                if (e !is EmptyNodeDataException) {
                    allEmptyData = false
                }
                domainManager.recordApiFailure(domain)
                lastError = e
            }
        }
        if (sawAnyError && allEmptyData && (path == "/album" || path == "/chapter")) {
            throw JmAlbumMissingException(queryParams["id"].orEmpty())
        }
        throw JmRetryExhaustedException(
            urlOrPath = path,
            triedDomains = tried.distinct(),
            message = "请求全部重试失败: $path (${tried.distinct().joinToString()})",
            cause = lastError,
        )
    }

    private fun resolveTimestamp(useFixed: Boolean): Long {
        if (!useFixed) return System.currentTimeMillis() / 1000L
        fixedTs?.let { return it }
        val now = System.currentTimeMillis() / 1000L
        fixedTs = now
        return now
    }

    private fun captureCookies(newCookies: Map<String, String>) {
        if (newCookies.isEmpty()) return
        cookies.putAll(newCookies)
    }

    private fun parseSetCookies(headers: List<String>): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (h in headers) {
            val pair = h.substringBefore(';').trim()
            val eq = pair.indexOf('=')
            if (eq > 0) {
                result[pair.substring(0, eq).trim()] = pair.substring(eq + 1).trim()
            }
        }
        return result
    }

    private fun parseOuterJsonObject(raw: String): JsonObject {
        val cleaned = raw.trim().trimStart('\uFEFF')
        if (cleaned.startsWith('{') && cleaned.endsWith('}')) {
            return runCatching { json.parseToJsonElement(cleaned) as? JsonObject }.getOrNull()
                ?: throw IOException("外层 JSON 解析失败: ${cleaned.take(180)}")
        }
        val firstBrace = cleaned.indexOf('{')
        val lastBrace = cleaned.lastIndexOf('}')
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            val slice = cleaned.substring(firstBrace, lastBrace + 1)
            return runCatching { json.parseToJsonElement(slice) as? JsonObject }.getOrNull()
                ?: throw IOException("截取 JSON 解析失败: ${cleaned.take(180)}")
        }
        throw IOException("响应不是 JSON 格式: ${cleaned.take(180)}")
    }

    private fun decodeEnvelopeData(dataEl: JsonElement?, ts: String): JsonElement? {
        if (dataEl == null || dataEl is JsonNull) return null
        if (dataEl is JsonPrimitive && dataEl.isString) {
            val content = dataEl.content
            if (content.isEmpty()) return null
            if (content.all { it.code < 0x80 }) {
                val plain = JmCrypto.decryptApiData(content, ts)
                if (plain.isBlank()) return null
                return runCatching { json.parseToJsonElement(plain) }.getOrElse { JsonPrimitive(plain) }
            }
            return dataEl
        }
        return dataEl
    }

    private fun isAuthExpired(httpCode: Int, outer: JsonObject, ts: String): Boolean {
        val code = outer.int("code", httpCode)
        if (httpCode != 401 && code != 401) return false
        val dataEl = outer["data"]
        if (dataEl is JsonArray && dataEl.isEmpty()) {
            return outer.str("errorMsg") == "Authentication fail."
        }
        if (dataEl is JsonPrimitive && dataEl.isString && dataEl.content.isNotBlank()) {
            val decoded = runCatching {
                json.parseToJsonElement(JmCrypto.decryptApiData(dataEl.content, ts)) as? JsonObject
            }.getOrNull() ?: return false
            if (decoded.str("type") == "auth_fail") return true
            val msg = decoded.str("msg")
            return decoded.str("status") == "fail" && JmConstants.API_AUTH_REQUIRED_KEYWORDS.any { it in msg }
        }
        return false
    }

    private fun requireStatusOk(obj: JsonObject) {
        val status = obj.str("status")
        if (status.isNotBlank() && status !in setOf("ok", "success", "1")) {
            throw JmException(obj.str("msg").ifBlank { obj.str("error").ifBlank { "操作失败: status=$status" } })
        }
    }

    private fun checkUserAction(resp: ApiResponseEnvelope): String {
        val rawData = resp.outerJson["data"]
        if (rawData == null || rawData is JsonNull || (rawData is JsonArray && rawData.isEmpty())) {
            return "操作成功"
        }
        val obj = resp.decodedElement as? JsonObject ?: return "操作成功"
        val status = obj.str("status", "ok")
        val code = obj.str("code", "200")
        val error = obj.str("error")
        if (status !in setOf("ok", "success", "1") || code != "200" || error.isNotBlank()) {
            throw JmException(obj.str("msg").ifBlank { error.ifBlank { "账号操作失败" } })
        }
        return obj.str("msg", "操作成功")
    }

    private fun parseAlbumSummaryList(arr: JsonArray): List<AlbumSummary> =
        arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id")
            if (id.isBlank()) return@mapNotNull null
            val authorRaw = obj["author"]
            val author = when (authorRaw) {
                is JsonArray -> authorRaw.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }.joinToString(", ")
                is JsonPrimitive -> authorRaw.content
                else -> ""
            }
            val categoryTitle = (obj["category"] as? JsonObject)?.str("title").orEmpty()
            AlbumSummary(
                id = id,
                name = obj.str("name").trim(),
                author = author.trim(),
                description = obj.str("description").trim(),
                tags = obj.strList("tags"),
                categoryTitle = categoryTitle,
                imageUrl = obj.str("image"),
            )
        }

    private fun parseComment(el: JsonElement): CommentItem? {
        val obj = el as? JsonObject ?: return null
        val cid = obj.str("CID").ifBlank { obj.str("cid") }
        val rawContent = obj.str("content")
        val plainContent = rawContent
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .trim()
        val replies = (obj["replys"] as? JsonArray).orEmpty().mapNotNull { parseComment(it) }
        return CommentItem(
            cid = cid,
            albumId = obj.str("AID"),
            userId = obj.str("UID"),
            username = obj.str("username"),
            nickname = obj.str("nickname").ifBlank { obj.str("username") },
            content = plainContent,
            addTime = obj.str("addtime"),
            likes = obj.str("likes", "0"),
            isSpoiler = obj.bool("spoiler") || obj.str("spoiler") == "1",
            replies = replies,
        )
    }

    private fun compareVersions(v1: String, v2: String): Int {
        val p1 = v1.split('.').map { it.toIntOrNull() ?: 0 }
        val p2 = v2.split('.').map { it.toIntOrNull() ?: 0 }
        val n = max(p1.size, p2.size)
        for (i in 0 until n) {
            val a = p1.getOrElse(i) { 0 }
            val b = p2.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }
}

private fun JsonObject.str(key: String, default: String = ""): String {
    val el = this[key] ?: return default
    if (el is JsonNull) return default
    return if (el is JsonPrimitive) el.content else default
}

private fun JsonObject.int(key: String, default: Int = 0): Int =
    str(key).toIntOrNull() ?: default

private fun JsonObject.bool(key: String): Boolean {
    val el = this[key] ?: return false
    if (el is JsonNull) return false
    if (el is JsonPrimitive) {
        return el.booleanOrNull ?: (el.content == "1" || el.content.equals("true", ignoreCase = true))
    }
    return false
}

private fun JsonObject.strList(key: String): List<String> {
    val el = this[key] ?: return emptyList()
    return when (el) {
        is JsonArray -> el.mapNotNull { runCatching { it.jsonPrimitive.content.trim() }.getOrNull() }.filter { it.isNotBlank() }
        is JsonPrimitive -> if (el.content.isBlank()) emptyList() else el.content.split(',', ' ').map { it.trim() }.filter { it.isNotBlank() }
        else -> emptyList()
    }
}
