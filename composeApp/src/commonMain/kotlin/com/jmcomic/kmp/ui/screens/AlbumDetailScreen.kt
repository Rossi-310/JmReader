package com.jmcomic.kmp.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.jmcomic.kmp.ui.components.JmIcons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jmcomic.kmp.core.model.AlbumDetail
import com.jmcomic.kmp.core.model.ChapterSummary
import com.jmcomic.kmp.core.model.CommentItem
import com.jmcomic.kmp.core.model.PagedResult
import com.jmcomic.kmp.core.storage.PlatformPaths
import com.jmcomic.kmp.core.util.JmTextParser
import com.jmcomic.kmp.ui.LocalAppContainer
import com.jmcomic.kmp.ui.components.AlbumGridCard
import com.jmcomic.kmp.ui.components.ErrorStateBox
import com.jmcomic.kmp.ui.imageloader.JmAsyncImage
import com.jmcomic.kmp.ui.imageloader.JmImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AlbumDetailScreen(
    albumId: String,
    entryKey: Long = 0L,
    revalidateOnOpen: Boolean = true,
    onRevalidateConsumed: () -> Unit = {},
    onBack: () -> Unit,
    onSearchTag: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenReader: (album: AlbumDetail, chapter: ChapterSummary, startPage: Int) -> Unit,
    onGoDownloads: () -> Unit,
) {
    val container = LocalAppContainer.current
    val api = container.apiClient
    val scope = rememberCoroutineScope()
    val progressMap by container.readingProgressFlow.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    var detail by remember { mutableStateOf<AlbumDetail?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var isFav by remember { mutableStateOf(false) }
    var isLiked by remember { mutableStateOf(false) }

    var selectedChapterIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectMode by remember { mutableStateOf(false) }
    var activeSection by remember { mutableStateOf(0) } // 0 = 章节, 1 = 评论, 2 = 相关推荐

    var comments by remember { mutableStateOf<List<CommentItem>>(emptyList()) }
    var commentPage by remember { mutableStateOf(1) }
    var commentHasMore by remember { mutableStateOf(false) }
    var commentDraft by remember { mutableStateOf("") }
    var loadingComments by remember { mutableStateOf(false) }

    val detailCacheKey = "album_detail:$albumId"
    val commentsCacheKey = "album_comments:$albumId:1"

    fun loadDetail(useCacheFirst: Boolean = true, fetchRemote: Boolean = true) {
        scope.launch {
            errorMsg = null
            statusBanner = null
            var hadCache = false
            if (useCacheFirst) {
                val cached = withContext(Dispatchers.IO) {
                    container.diskCache.getJson<AlbumDetail>(detailCacheKey)
                }
                if (cached != null) {
                    hadCache = true
                    detail = cached
                    isFav = cached.isFavorite
                    isLiked = cached.isLiked
                    isLoading = false
                    if (!fetchRemote) {
                        isRefreshing = false
                        return@launch
                    }
                    isRefreshing = true
                } else {
                    isLoading = detail == null
                    isRefreshing = detail != null
                }
            } else {
                isLoading = detail == null
                isRefreshing = detail != null
            }

            try {
                val res = api.getAlbumDetail(albumId, useCache = false)
                withContext(Dispatchers.IO) {
                    container.diskCache.putJson(detailCacheKey, res)
                }
                val changed = detail != res
                if (changed || !hadCache) {
                    detail = res
                    isFav = res.isFavorite
                    isLiked = res.isLiked
                    if (hadCache && changed) {
                        statusBanner = "已更新最新数据"
                        launch {
                            delay(2500)
                            if (statusBanner == "已更新最新数据") statusBanner = null
                        }
                    }
                }
            } catch (e: Exception) {
                if (detail != null) {
                    statusBanner = "当前显示缓存 · 刷新失败（点击重试）"
                } else {
                    errorMsg = e.message ?: "获取本子详情失败"
                }
            } finally {
                isLoading = false
                isRefreshing = false
            }
        }
    }

    fun loadComments(page: Int = 1, append: Boolean = false) {
        scope.launch {
            loadingComments = true
            var hadCommentCache = false
            if (page == 1 && !append && comments.isEmpty()) {
                val cached = withContext(Dispatchers.IO) {
                    container.diskCache.getJson<PagedResult<CommentItem>>(commentsCacheKey)
                }
                if (cached != null) {
                    hadCommentCache = true
                    comments = cached.items
                    commentPage = 1
                    commentHasMore = cached.hasMore
                }
            }
            try {
                val res = api.getComments(albumId, page)
                if (page == 1 && !append) {
                    withContext(Dispatchers.IO) {
                        container.diskCache.putJson(commentsCacheKey, res)
                    }
                }
                comments = if (append) comments + res.items else res.items
                commentPage = page
                commentHasMore = res.hasMore
            } catch (e: Exception) {
                if (!hadCommentCache && comments.isEmpty()) {
                    snackbarHostState.showSnackbar(e.message ?: "评论加载失败")
                }
            } finally {
                loadingComments = false
            }
        }
    }

    LaunchedEffect(albumId, entryKey) {
        detail = null
        comments = emptyList()
        val shouldRefresh = revalidateOnOpen
        if (shouldRefresh) onRevalidateConsumed()
        loadDetail(useCacheFirst = true, fetchRemote = shouldRefresh)
    }

    LaunchedEffect(activeSection, albumId) {
        if (activeSection == 1 && comments.isEmpty()) {
            loadComments(1, false)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Text(
                        text = detail?.name ?: "JM$albumId",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(JmIcons.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(
                        enabled = !isLoading && !isRefreshing,
                        onClick = { loadDetail(useCacheFirst = false) },
                    ) {
                        Icon(JmIcons.Refresh, contentDescription = "刷新")
                    }
                    IconButton(onClick = {
                        PlatformPaths.copyToClipboard("JM$albumId")
                        scope.launch { snackbarHostState.showSnackbar("已复制车号 JM$albumId") }
                    }) {
                        Icon(JmIcons.ContentCopy, contentDescription = "复制车号")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (isRefreshing && detail != null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
            }
            statusBanner?.let { banner ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clickable {
                            if (banner.contains("失败")) loadDetail(useCacheFirst = false) else statusBanner = null
                        },
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = banner,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                isLoading && detail == null -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                errorMsg != null && detail == null -> ErrorStateBox(
                    message = errorMsg.orEmpty(),
                    onRetry = { loadDetail(useCacheFirst = false) },
                    modifier = Modifier.align(Alignment.Center),
                )
                detail != null -> {
                    val album = detail!!
                    val savedProgress = progressMap[album.id]

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // 头部信息卡片
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                JmAsyncImage(
                                    request = JmImageRequest.Cover(album.id, thumb = false),
                                    contentDescription = album.name,
                                    modifier = Modifier
                                        .width(138.dp)
                                        .aspectRatio(3f / 4f)
                                        .clip(RoundedCornerShape(12.dp)),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = album.name,
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val oname = remember(album.name) { JmTextParser.extractOriginalTitle(album.name) }
                                    if (oname.isNotBlank() && oname != album.name) {
                                        Text(
                                            text = oname,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        AssistChip(
                                            onClick = {
                                                PlatformPaths.copyToClipboard("JM${album.id}")
                                                scope.launch { snackbarHostState.showSnackbar("已复制 JM${album.id}") }
                                            },
                                            label = { Text("JM${album.id}") },
                                        )
                                        if (album.pubDate.isNotBlank()) {
                                            Text(
                                                text = album.pubDate,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.align(Alignment.CenterVertically),
                                            )
                                        }
                                    }
                                    Text(
                                        text = "${album.pageCount} 页 · ${album.views} 浏览 · ${album.likes} 喜欢 · ${album.commentCount} 评论",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (album.authors.isNotEmpty()) {
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            album.authors.forEach { author ->
                                                SuggestionChip(
                                                    onClick = { onSearchTag(author) },
                                                    label = { Text("作者: $author") },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 简介
                        if (album.description.isNotBlank()) {
                            item {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = album.description,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            }
                        }

                        // 标签 / 角色 / 原作
                        if (album.tags.isNotEmpty() || album.actors.isNotEmpty() || album.works.isNotEmpty()) {
                            item {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    album.works.forEach { w ->
                                        AssistChip(onClick = { onSearchTag(w) }, label = { Text("原作: $w") })
                                    }
                                    album.actors.forEach { a ->
                                        AssistChip(onClick = { onSearchTag(a) }, label = { Text("角色: $a") })
                                    }
                                    album.tags.forEach { tag ->
                                        FilterChip(
                                            selected = false,
                                            onClick = { onSearchTag(tag) },
                                            label = { Text(tag) },
                                        )
                                    }
                                }
                            }
                        }

                        // 主操作栏
                        item {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(onClick = {
                                    val targetChapter = savedProgress?.let { p ->
                                        album.chapters.firstOrNull { it.id == p.chapterId }
                                    } ?: album.chapters.firstOrNull()
                                    if (targetChapter != null) {
                                        val startPage = if (savedProgress?.chapterId == targetChapter.id) savedProgress.pageIndex else 0
                                        onOpenReader(album, targetChapter, startPage)
                                    }
                                }) {
                                    Icon(JmIcons.MenuBook, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (savedProgress != null) {
                                            "继续阅读 (第${savedProgress.chapterIndex}话 P${savedProgress.pageIndex + 1})"
                                        } else {
                                            "在线阅读"
                                        }
                                    )
                                }

                                FilledTonalButton(onClick = {
                                    container.downloadEngine.enqueueAlbum(album, selectedChapterIds.ifEmpty { null })
                                    selectMode = false
                                    selectedChapterIds = emptySet()
                                    scope.launch {
                                        val res = snackbarHostState.showSnackbar(
                                            message = "已加入下载队列",
                                            actionLabel = "查看下载",
                                        )
                                        if (res == SnackbarResult.ActionPerformed) onGoDownloads()
                                    }
                                }) {
                                    Icon(JmIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (selectedChapterIds.isNotEmpty()) {
                                            "下载已选 (${selectedChapterIds.size}话)"
                                        } else {
                                            "整本下载"
                                        }
                                    )
                                }

                                OutlinedButton(onClick = {
                                    scope.launch {
                                        try {
                                            val (added, msg) = api.toggleFavorite(album.id)
                                            isFav = added
                                            val updated = (detail ?: album).copy(isFavorite = added)
                                            detail = updated
                                            withContext(Dispatchers.IO) {
                                                container.diskCache.putJson(detailCacheKey, updated)
                                            }
                                            snackbarHostState.showSnackbar(msg.ifBlank { if (added) "已收藏" else "已取消收藏" })
                                        } catch (e: Exception) {
                                            snackbarHostState.showSnackbar(e.message ?: "请先登录账号")
                                        }
                                    }
                                }) {
                                    Icon(
                                        if (isFav) JmIcons.Bookmark else JmIcons.BookmarkBorder,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isFav) "已收藏" else "收藏")
                                }

                                OutlinedButton(onClick = {
                                    scope.launch {
                                        try {
                                            val msg = api.likeAlbum(album.id)
                                            isLiked = true
                                            val updated = (detail ?: album).copy(isLiked = true)
                                            detail = updated
                                            withContext(Dispatchers.IO) {
                                                container.diskCache.putJson(detailCacheKey, updated)
                                            }
                                            snackbarHostState.showSnackbar(msg)
                                        } catch (e: Exception) {
                                            snackbarHostState.showSnackbar(e.message ?: "点赞失败")
                                        }
                                    }
                                }) {
                                    Icon(
                                        if (isLiked) JmIcons.Favorite else JmIcons.FavoriteBorder,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isLiked) "已喜欢" else "喜欢")
                                }

                                if (album.chapters.size > 1) {
                                    OutlinedButton(onClick = {
                                        selectMode = !selectMode
                                        if (!selectMode) selectedChapterIds = emptySet()
                                    }) {
                                        Text(if (selectMode) "取消多选" else "选章下载")
                                    }
                                }
                            }
                        }

                        // 分区切换：章节 / 评论 / 相关推荐
                        item {
                            TabRow(selectedTabIndex = activeSection) {
                                Tab(
                                    selected = activeSection == 0,
                                    onClick = { activeSection = 0 },
                                    text = { Text("章节 (${album.chapters.size})") },
                                )
                                Tab(
                                    selected = activeSection == 1,
                                    onClick = { activeSection = 1 },
                                    text = { Text("评论 (${album.commentCount})") },
                                )
                                Tab(
                                    selected = activeSection == 2,
                                    onClick = { activeSection = 2 },
                                    text = { Text("相关 (${album.relatedAlbums.size})") },
                                )
                            }
                        }

                        when (activeSection) {
                            0 -> {
                                items(album.chapters, key = { it.id }) { chapter ->
                                    val checked = chapter.id in selectedChapterIds
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                        else MaterialTheme.colorScheme.surface,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (selectMode) {
                                                    selectedChapterIds = if (checked) selectedChapterIds - chapter.id
                                                    else selectedChapterIds + chapter.id
                                                } else {
                                                    onOpenReader(album, chapter, 0)
                                                }
                                            },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            if (selectMode) {
                                                Checkbox(
                                                    checked = checked,
                                                    onCheckedChange = {
                                                        selectedChapterIds = if (it) selectedChapterIds + chapter.id
                                                        else selectedChapterIds - chapter.id
                                                    },
                                                )
                                                Spacer(Modifier.width(6.dp))
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(chapter.displayTitle, style = MaterialTheme.typography.titleSmall)
                                                Text(
                                                    "ID: ${chapter.id}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            if (savedProgress?.chapterId == chapter.id) {
                                                Text(
                                                    "看到 P${savedProgress.pageIndex + 1}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(end = 8.dp),
                                                )
                                            }
                                            Icon(
                                                JmIcons.Download,
                                                contentDescription = "下载本话",
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        container.downloadEngine.enqueueAlbum(album, setOf(chapter.id))
                                                        scope.launch {
                                                            snackbarHostState.showSnackbar("已加入下载: ${chapter.displayTitle}")
                                                        }
                                                    }
                                                    .padding(6.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            1 -> {
                                item {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = commentDraft,
                                            onValueChange = { commentDraft = it },
                                            modifier = Modifier.weight(1f),
                                            placeholder = {
                                                Text(if (api.isLoggedIn()) "发表你的评论..." else "请先在【我的/设置】登录后发表评论")
                                            },
                                            singleLine = true,
                                        )
                                        Button(
                                            enabled = commentDraft.isNotBlank(),
                                            onClick = {
                                                scope.launch {
                                                    try {
                                                        val msg = api.postComment(album.id, commentDraft.trim())
                                                        commentDraft = ""
                                                        snackbarHostState.showSnackbar(msg)
                                                        loadComments(1, false)
                                                    } catch (e: Exception) {
                                                        snackbarHostState.showSnackbar(e.message ?: "评论失败")
                                                    }
                                                }
                                            },
                                        ) { Text("发送") }
                                    }
                                }
                                if (loadingComments && comments.isEmpty()) {
                                    item {
                                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator()
                                        }
                                    }
                                } else {
                                    items(comments, key = { it.cid }) { c ->
                                        CommentCard(c)
                                    }
                                    if (commentHasMore) {
                                        item {
                                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                                OutlinedButton(onClick = { loadComments(commentPage + 1, true) }) {
                                                    Text("加载更多评论")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            2 -> {
                                item {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        album.relatedAlbums.forEach { rel ->
                                            AlbumGridCard(
                                                album = rel,
                                                onClick = { onOpenAlbum(rel.id) },
                                                modifier = Modifier.width(150.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun CommentCard(comment: CommentItem) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = comment.nickname.ifBlank { "匿名用户" },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = comment.addTime,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(text = comment.content, style = MaterialTheme.typography.bodyMedium)
            if (comment.replies.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        comment.replies.forEach { reply ->
                            Text(
                                text = "${reply.nickname}: ${reply.content}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
    }
}
