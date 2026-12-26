package com.jmcomic.kmp.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jmcomic.kmp.core.model.*
import com.jmcomic.kmp.core.network.JmApiClient
import com.jmcomic.kmp.core.storage.JmDiskCache
import kotlinx.coroutines.*

enum class DiscoverTab(val label: String) {
    LATEST("最新更新"),
    CATEGORY("分类排行"),
    WEEK("每周必看"),
    SERIALIZATION("连载日程"),
    RANDOM("随机推荐"),
}

/**
 * 发现页长生命周期状态管理器：
 * 1. 保存在 AppContainer 上，切到下载/书架/设置/详情/阅读再返回时完整保留 Tab、搜索词、筛选条件、已加载列表与滚动偏移。
 * 2. 结合 JmDiskCache 实现 Stale-While-Revalidate (SWR)：先秒开本地缓存，再静默请求最新数据，有变化才刷新列表。
 */
class DiscoverStateHolder(
    private val apiClient: JmApiClient,
    private val diskCache: JmDiskCache,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Job? = null
    private var hotTagsJob: Job? = null
    private var bannerJob: Job? = null

    var activeTab by mutableStateOf(DiscoverTab.LATEST)
    var searchText by mutableStateOf("")
    var activeSearchQuery by mutableStateOf("")
    var searchOrder by mutableStateOf(JmOrderBy.LATEST)

    var selectedCategory by mutableStateOf(JmCategory.ALL)
    var selectedSubCategory by mutableStateOf<String?>(null)
    var categoryOrder by mutableStateOf(JmOrderBy.VIEW)
    var categoryTime by mutableStateOf(JmTimeRange.WEEK)

    var weekMeta by mutableStateOf<WeekMetadata?>(null)
    var selectedWeekCategoryId by mutableStateOf("")
    var selectedWeekType by mutableStateOf(JmWeekType.MANGA.apiValue)

    var serType by mutableStateOf(JmSerializationType.ALL)
    var serDate by mutableStateOf("0")

    var hotTags by mutableStateOf<List<String>>(emptyList())
    var items by mutableStateOf<List<AlbumSummary>>(emptyList())
    var currentPage by mutableStateOf(1)
    var hasMore by mutableStateOf(false)

    var isLoading by mutableStateOf(false)
    var isRefreshing by mutableStateOf(false)
    var errorMsg by mutableStateOf<String?>(null)
    var statusBanner by mutableStateOf<String?>(null)

    var savedScrollIndex by mutableStateOf(0)
    var savedScrollOffset by mutableStateOf(0)
    var scrollResetToken by mutableStateOf(0)

    private var hasInitializedOnce = false

    fun currentCacheKey(): String {
        if (activeSearchQuery.isNotBlank()) {
            return "discover:search:${activeSearchQuery.trim().lowercase()}:${searchOrder.apiValue}"
        }
        return when (activeTab) {
            DiscoverTab.LATEST -> "discover:latest"
            DiscoverTab.CATEGORY -> "discover:category:${selectedCategory.apiValue}:${selectedSubCategory.orEmpty()}:${categoryOrder.apiValue}:${categoryTime.apiValue}"
            DiscoverTab.WEEK -> "discover:week:${selectedWeekCategoryId}:${selectedWeekType}"
            DiscoverTab.SERIALIZATION -> "discover:serialization:${serDate}:${serType.apiValue}"
            DiscoverTab.RANDOM -> "discover:random"
        }
    }

    fun ensureInitialLoaded() {
        if (hasInitializedOnce) return
        hasInitializedOnce = true
        loadHotTagsWithSwr()
        loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = false)
    }

    private fun loadHotTagsWithSwr() {
        hotTagsJob?.cancel()
        hotTagsJob = scope.launch {
            val cached = withContext(Dispatchers.IO) {
                diskCache.getJson<List<String>>(HOT_TAGS_CACHE_KEY)
            }
            if (!cached.isNullOrEmpty() && hotTags.isEmpty()) {
                hotTags = cached.take(18)
            }
            val fresh = runCatching { apiClient.hotTags() }.getOrNull()
            if (!fresh.isNullOrEmpty()) {
                val sliced = fresh.take(18)
                hotTags = sliced
                withContext(Dispatchers.IO) {
                    diskCache.putJson(HOT_TAGS_CACHE_KEY, sliced)
                }
            }
        }
    }

    fun loadCurrentView(
        page: Int = 1,
        append: Boolean = false,
        useCacheFirst: Boolean = !append,
        resetScroll: Boolean = false,
    ) {
        loadJob?.cancel()
        if (resetScroll) {
            savedScrollIndex = 0
            savedScrollOffset = 0
            scrollResetToken++
        }
        loadJob = scope.launch {
            if (append) {
                loadMorePage(page)
            } else {
                loadFirstPageWithSwr(useCacheFirst = useCacheFirst)
            }
        }
    }

    private suspend fun loadFirstPageWithSwr(useCacheFirst: Boolean) {
        errorMsg = null
        dismissBanner()

        val isSearch = activeSearchQuery.isNotBlank()
        // 周必看首次进入时先读取缓存元数据以便构造稳定 cacheKey
        if (!isSearch && activeTab == DiscoverTab.WEEK && weekMeta == null) {
            val cachedMeta = withContext(Dispatchers.IO) {
                diskCache.getJson<WeekMetadata>(WEEK_META_CACHE_KEY)
            }
            if (cachedMeta != null) {
                weekMeta = cachedMeta
                if (selectedWeekCategoryId.isBlank()) {
                    selectedWeekCategoryId = cachedMeta.categories.firstOrNull()?.id.orEmpty()
                }
            }
        }

        val cacheKey = currentCacheKey()
        var hadCache = false

        if (useCacheFirst && (isSearch || activeTab != DiscoverTab.WEEK || selectedWeekCategoryId.isNotBlank())) {
            val cached = withContext(Dispatchers.IO) {
                diskCache.getJson<CachedAlbumPage>(cacheKey)
            }
            if (cached != null && cached.items.isNotEmpty()) {
                hadCache = true
                items = cached.items
                hasMore = cached.hasMore
                currentPage = 1
                isLoading = false
                isRefreshing = true
            } else {
                items = emptyList()
                hasMore = false
                currentPage = 1
                isLoading = true
                isRefreshing = false
            }
        } else {
            if (items.isEmpty()) {
                isLoading = true
                isRefreshing = false
            } else {
                isLoading = false
                isRefreshing = true
            }
        }

        try {
            val result = fetchPageFromNetwork(page = 1)
            val resolvedKey = currentCacheKey()
            withContext(Dispatchers.IO) {
                diskCache.putJson(
                    resolvedKey,
                    CachedAlbumPage(items = result.items, hasMore = result.hasMore, currentPage = 1),
                )
            }
            val changed = result.items != items
            if (changed || !hadCache) {
                items = result.items
                if (hadCache) {
                    showTransientBanner("已更新最新数据", autoDismissMs = 2500L)
                }
            }
            hasMore = result.hasMore
            currentPage = 1
            errorMsg = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message ?: "网络异常"
            if (items.isNotEmpty()) {
                showTransientBanner("已加载缓存（刷新失败：$msg）", autoDismissMs = null)
            } else {
                errorMsg = msg.ifBlank { "加载失败，请检查网络或代理设置" }
            }
        } finally {
            isLoading = false
            isRefreshing = false
        }
    }

    private suspend fun loadMorePage(page: Int) {
        isLoading = true
        errorMsg = null
        try {
            val result = fetchPageFromNetwork(page = page)
            items = (items + result.items).distinctBy { it.id }
            currentPage = page
            hasMore = result.hasMore
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            showTransientBanner("加载更多失败：${e.message ?: "网络异常"}", autoDismissMs = 3000L)
        } finally {
            isLoading = false
        }
    }

    private suspend fun fetchPageFromNetwork(page: Int): CachedAlbumPage {
        if (activeSearchQuery.isNotBlank()) {
            val res = apiClient.search(
                query = activeSearchQuery,
                page = page,
                orderBy = searchOrder,
            )
            return CachedAlbumPage(items = res.items, hasMore = res.hasMore, currentPage = page)
        }

        return when (activeTab) {
            DiscoverTab.LATEST -> {
                val res = apiClient.latest(page)
                CachedAlbumPage(items = res.items, hasMore = res.items.isNotEmpty(), currentPage = page)
            }
            DiscoverTab.CATEGORY -> {
                val res = apiClient.categoriesFilter(
                    page = page,
                    category = selectedCategory.apiValue,
                    subCategory = selectedSubCategory,
                    orderBy = categoryOrder,
                    time = categoryTime,
                )
                CachedAlbumPage(items = res.items, hasMore = res.hasMore, currentPage = page)
            }
            DiscoverTab.WEEK -> {
                val meta = if (page == 1) {
                    val fetchedMeta = runCatching { apiClient.getWeekMetadata() }.getOrNull()
                    if (fetchedMeta != null) {
                        weekMeta = fetchedMeta
                        withContext(Dispatchers.IO) {
                            diskCache.putJson(WEEK_META_CACHE_KEY, fetchedMeta)
                        }
                        fetchedMeta
                    } else {
                        weekMeta ?: throw IllegalStateException("获取每周必看元数据失败")
                    }
                } else {
                    weekMeta ?: apiClient.getWeekMetadata().also { weekMeta = it }
                }
                val targetCat = selectedWeekCategoryId.ifBlank {
                    meta.categories.firstOrNull()?.id.orEmpty().also { selectedWeekCategoryId = it }
                }
                if (targetCat.isNotBlank()) {
                    val res = apiClient.weekFilter(targetCat, selectedWeekType, page)
                    CachedAlbumPage(items = res.items, hasMore = res.hasMore, currentPage = page)
                } else {
                    CachedAlbumPage(items = emptyList(), hasMore = false, currentPage = page)
                }
            }
            DiscoverTab.SERIALIZATION -> {
                val res = apiClient.serialization(date = serDate, serType = serType.apiValue, page = page)
                CachedAlbumPage(items = res.items, hasMore = res.hasMore, currentPage = page)
            }
            DiscoverTab.RANDOM -> {
                val res = apiClient.randomRecommend()
                CachedAlbumPage(items = res, hasMore = false, currentPage = 1)
            }
        }
    }

    private fun showTransientBanner(message: String, autoDismissMs: Long?) {
        bannerJob?.cancel()
        statusBanner = message
        if (autoDismissMs != null) {
            bannerJob = scope.launch {
                delay(autoDismissMs)
                if (statusBanner == message) statusBanner = null
            }
        }
    }

    fun dismissBanner() {
        bannerJob?.cancel()
        statusBanner = null
    }

    fun refreshCurrentView() {
        loadCurrentView(page = 1, append = false, useCacheFirst = false, resetScroll = false)
    }

    fun selectTab(tab: DiscoverTab) {
        if (activeTab != tab) {
            activeTab = tab
            loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
        } else {
            // 再次点击当前 Tab 刷新最新数据（随机推荐直接换一批）
            refreshCurrentView()
        }
    }

    fun submitSearch(rawQuery: String = searchText) {
        val q = rawQuery.trim()
        searchText = q
        activeSearchQuery = q
        loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
    }

    fun clearSearch() {
        searchText = ""
        if (activeSearchQuery.isNotEmpty()) {
            activeSearchQuery = ""
            loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
        }
    }

    fun applyExternalSearch(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        hasInitializedOnce = true
        searchText = q
        activeSearchQuery = q
        loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
    }

    fun selectSearchOrder(order: JmOrderBy) {
        searchOrder = order
        loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
    }

    fun selectCategory(category: JmCategory) {
        selectedCategory = category
        selectedSubCategory = null
        loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
    }

    fun selectSubCategory(sub: String?) {
        selectedSubCategory = sub
        loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
    }

    fun selectCategoryOrder(order: JmOrderBy) {
        categoryOrder = order
        loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
    }

    fun selectCategoryTime(time: JmTimeRange) {
        categoryTime = time
        loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
    }

    fun selectWeekCategory(categoryId: String) {
        selectedWeekCategoryId = categoryId
        loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
    }

    fun selectWeekType(typeId: String) {
        selectedWeekType = typeId
        loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
    }

    fun selectSerType(type: JmSerializationType) {
        serType = type
        loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
    }

    fun selectSerDate(dateCode: String) {
        serDate = dateCode
        loadCurrentView(page = 1, append = false, useCacheFirst = true, resetScroll = true)
    }

    fun updateScrollPosition(index: Int, offset: Int) {
        savedScrollIndex = index
        savedScrollOffset = offset
    }

    fun shutdown() {
        scope.cancel()
    }

    companion object {
        const val HOT_TAGS_CACHE_KEY = "discover:hot_tags"
        const val WEEK_META_CACHE_KEY = "discover:week_meta"
    }
}
