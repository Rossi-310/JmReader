package com.jmcomic.kmp.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.jmcomic.kmp.ui.components.JmIcons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.jmcomic.kmp.core.model.ChapterDetail
import com.jmcomic.kmp.core.model.ChapterSummary
import com.jmcomic.kmp.core.model.ReaderMode
import com.jmcomic.kmp.core.model.ReadingProgress
import com.jmcomic.kmp.ui.LocalAppContainer
import com.jmcomic.kmp.ui.components.EmptyStateBox
import com.jmcomic.kmp.ui.components.ErrorStateBox
import com.jmcomic.kmp.ui.imageloader.JmAsyncImage
import com.jmcomic.kmp.ui.imageloader.JmImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class ReaderLaunchArgs(
    val albumId: String,
    val albumTitle: String,
    val chapters: List<ChapterSummary>,
    val initialChapterIndex: Int,
    val initialPage: Int = 0,
    val localChapterFilesMap: Map<String, List<String>> = emptyMap(),
)

@Composable
fun ReaderScreen(
    args: ReaderLaunchArgs,
    onClose: () -> Unit,
) {
    val container = LocalAppContainer.current
    val settings by container.settingsFlow.collectAsState()
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }

    var currentChapterIdx by remember {
        mutableStateOf(args.initialChapterIndex.coerceIn(0, (args.chapters.size - 1).coerceAtLeast(0)))
    }
    val currentChapter = args.chapters.getOrNull(currentChapterIdx)

    var readerMode by remember { mutableStateOf(settings.defaultReaderMode) }
    var fitReadableWidth by remember { mutableStateOf(true) }
    var showHud by remember { mutableStateOf(true) }
    var zoomScale by remember { mutableStateOf(1f) }
    var panX by remember { mutableStateOf(0f) }
    var panY by remember { mutableStateOf(0f) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var currentPage by remember { mutableStateOf(args.initialPage.coerceAtLeast(0)) }

    var pageRequests by remember { mutableStateOf<List<JmImageRequest>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var activeStepPage by remember { mutableStateOf<(Int) -> Unit>({}) }
    var activeJumpToPage by remember { mutableStateOf<(Int) -> Unit>({}) }

    val totalPages = pageRequests.size
    val spreadCount = if (totalPages == 0) 0 else (totalPages + 1) / 2

    fun resetTransform() {
        zoomScale = 1f
        panX = 0f
        panY = 0f
    }

    fun applyZoom(newScale: Float) {
        val clamped = newScale.coerceIn(1f, 3.5f)
        zoomScale = clamped
        if (clamped <= 1.01f) {
            panX = 0f
            panY = 0f
        } else {
            val maxX = containerSize.width * (clamped - 1f) / 2f
            val maxY = containerSize.height * (clamped - 1f) / 2f
            panX = panX.coerceIn(-maxX, maxX)
            panY = panY.coerceIn(-maxY, maxY)
        }
    }

    fun loadChapterPages(chapter: ChapterSummary, startPage: Int) {
        scope.launch {
            errorMsg = null
            resetTransform()
            val localFiles = args.localChapterFilesMap[chapter.id]
                ?.filter { path -> File(path).let { it.isFile && it.length() > 0L } }
            if (!localFiles.isNullOrEmpty()) {
                val reqs = localFiles.map { JmImageRequest.LocalFile(it) }
                val safePage = startPage.coerceIn(0, (reqs.size - 1).coerceAtLeast(0))
                pageRequests = reqs
                currentPage = safePage
                container.imageLoader.prefetch(reqs.drop(safePage).take(4))
                isLoading = false
                return@launch
            }

            // 1. 先尝试从统一磁盘缓存秒开章节结构（图片字节本身也会命中 JmDiskCache）
            val cacheKey = "chapter_detail:${chapter.id}"
            val cached = withContext(Dispatchers.IO) {
                container.diskCache.getJson<ChapterDetail>(cacheKey)
            }
            if (cached != null && cached.images.isNotEmpty()) {
                val cachedReqs = cached.images.map { ref ->
                    JmImageRequest.ChapterPage(
                        photoId = cached.id,
                        scrambleId = cached.scrambleId,
                        page = ref,
                    )
                }
                val safePage = startPage.coerceIn(0, (cachedReqs.size - 1).coerceAtLeast(0))
                pageRequests = cachedReqs
                currentPage = safePage
                container.imageLoader.prefetch(cachedReqs.drop(safePage).take(4))
                isLoading = false
            } else {
                isLoading = true
            }

            // 2. 后台静默校验最新章节列表，有变更则刷新并回写缓存
            try {
                val chDetail = container.apiClient.getChapterDetail(chapter.id)
                withContext(Dispatchers.IO) {
                    container.diskCache.putJson(cacheKey, chDetail)
                }
                val freshReqs = chDetail.images.map { ref ->
                    JmImageRequest.ChapterPage(
                        photoId = chDetail.id,
                        scrambleId = chDetail.scrambleId,
                        page = ref,
                    )
                }
                val changed = cached == null ||
                    cached.images != chDetail.images ||
                    cached.scrambleId != chDetail.scrambleId
                if (changed) {
                    val targetPage = if (cached == null) startPage else currentPage
                    val safePage = targetPage.coerceIn(0, (freshReqs.size - 1).coerceAtLeast(0))
                    pageRequests = freshReqs
                    currentPage = safePage
                    if (freshReqs.isNotEmpty()) {
                        container.imageLoader.prefetch(freshReqs.drop(safePage).take(4))
                    }
                }
            } catch (e: Exception) {
                if (cached == null || cached.images.isEmpty()) {
                    pageRequests = emptyList()
                    errorMsg = e.message ?: "章节图片列表加载失败"
                }
            } finally {
                // 不在 isLoading=true 时调用 scrollToItem/scrollToPage，避免等待首帧布局死锁
                isLoading = false
            }
        }
    }

    LaunchedEffect(currentChapter?.id) {
        val ch = currentChapter ?: return@LaunchedEffect
        val initPage = if (currentChapterIdx == args.initialChapterIndex) args.initialPage else 0
        loadChapterPages(ch, initPage)
    }

    // 跟随滚动/翻页实时预读并记录阅读进度
    LaunchedEffect(currentPage, currentChapter?.id, totalPages) {
        val ch = currentChapter ?: return@LaunchedEffect
        if (totalPages <= 0) return@LaunchedEffect
        container.imageLoader.prefetch(pageRequests.drop(currentPage + 1).take(3))
        container.saveReadingProgress(
            ReadingProgress(
                albumId = args.albumId,
                chapterId = ch.id,
                chapterIndex = ch.index,
                chapterTitle = ch.name,
                pageIndex = currentPage,
                totalPages = totalPages,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0D))
            .onSizeChanged { containerSize = it }
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.Escape -> {
                            onClose()
                            true
                        }
                        Key.DirectionRight, Key.PageDown, Key.Spacebar -> {
                            activeStepPage(if (readerMode == ReaderMode.SINGLE_RTL) -1 else 1)
                            true
                        }
                        Key.DirectionLeft, Key.PageUp -> {
                            activeStepPage(if (readerMode == ReaderMode.SINGLE_RTL) 1 else -1)
                            true
                        }
                        Key.DirectionDown -> {
                            if (readerMode != ReaderMode.VERTICAL) {
                                activeStepPage(1); true
                            } else false
                        }
                        Key.DirectionUp -> {
                            if (readerMode != ReaderMode.VERTICAL) {
                                activeStepPage(-1); true
                            } else false
                        }
                        Key.Equals, Key.NumPadAdd -> {
                            applyZoom(zoomScale + 0.25f); true
                        }
                        Key.Minus, Key.NumPadSubtract -> {
                            applyZoom(zoomScale - 0.25f); true
                        }
                        Key.Zero, Key.NumPad0 -> {
                            resetTransform(); true
                        }
                        else -> false
                    }
                } else false
            }
            // Windows Ctrl + 滚轮平滑缩放
            .pointerInput(containerSize) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Scroll && event.keyboardModifiers.isCtrlPressed) {
                            val scrollDelta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                            applyZoom(zoomScale - scrollDelta * 0.12f)
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
            },
    ) {
        when {
            isLoading -> {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            errorMsg != null -> {
                ErrorStateBox(
                    message = errorMsg.orEmpty(),
                    onRetry = { currentChapter?.let { loadChapterPages(it, currentPage) } },
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            pageRequests.isEmpty() -> {
                EmptyStateBox(
                    title = "该章节暂无图片",
                    subtitle = "可以尝试切换章节或返回重试",
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            else -> {
                key(currentChapter?.id, totalPages, readerMode) {
                    val safeInitPage = currentPage.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                    val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeInitPage)
                    val singlePagerState = rememberPagerState(
                        initialPage = safeInitPage,
                        pageCount = { totalPages },
                    )
                    val doublePagerState = rememberPagerState(
                        initialPage = (safeInitPage / 2).coerceIn(0, (spreadCount - 1).coerceAtLeast(0)),
                        pageCount = { spreadCount.coerceAtLeast(1) },
                    )

                    LaunchedEffect(listState, singlePagerState, doublePagerState, readerMode) {
                        when (readerMode) {
                            ReaderMode.VERTICAL -> snapshotFlow { listState.firstVisibleItemIndex }
                                .distinctUntilChanged()
                                .collect { idx -> currentPage = idx.coerceIn(0, totalPages - 1) }
                            ReaderMode.SINGLE_LTR, ReaderMode.SINGLE_RTL -> snapshotFlow { singlePagerState.currentPage }
                                .distinctUntilChanged()
                                .collect { idx ->
                                    currentPage = idx.coerceIn(0, totalPages - 1)
                                    resetTransform()
                                }
                            ReaderMode.DOUBLE_PAGE -> snapshotFlow { doublePagerState.currentPage }
                                .distinctUntilChanged()
                                .collect { spreadIdx ->
                                    currentPage = (spreadIdx * 2).coerceIn(0, totalPages - 1)
                                    resetTransform()
                                }
                        }
                    }

                    SideEffect {
                        activeStepPage = { delta ->
                            scope.launch {
                                when (readerMode) {
                                    ReaderMode.VERTICAL -> {
                                        val target = (currentPage + delta).coerceIn(0, totalPages - 1)
                                        listState.animateScrollToItem(target)
                                    }
                                    ReaderMode.SINGLE_LTR, ReaderMode.SINGLE_RTL -> {
                                        val target = (singlePagerState.currentPage + delta).coerceIn(0, totalPages - 1)
                                        singlePagerState.animateScrollToPage(target)
                                    }
                                    ReaderMode.DOUBLE_PAGE -> {
                                        val target = (doublePagerState.currentPage + delta).coerceIn(0, (spreadCount - 1).coerceAtLeast(0))
                                        doublePagerState.animateScrollToPage(target)
                                    }
                                }
                            }
                        }
                        activeJumpToPage = { idx ->
                            val safe = idx.coerceIn(0, totalPages - 1)
                            currentPage = safe
                            scope.launch {
                                when (readerMode) {
                                    ReaderMode.VERTICAL -> listState.scrollToItem(safe)
                                    ReaderMode.DOUBLE_PAGE -> doublePagerState.scrollToPage(safe / 2)
                                    else -> singlePagerState.scrollToPage(safe)
                                }
                            }
                        }
                    }

                    // 自定义多指缩放与放大后平移手势：单指未放大时不消费事件，保证滚动/翻页流畅
                    val zoomPanModifier = Modifier
                        .fillMaxSize()
                        .pointerInput(readerMode, containerSize) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                do {
                                    val event = awaitPointerEvent()
                                    val pressedCount = event.changes.count { it.pressed }
                                    if (pressedCount >= 2) {
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        val nextScale = (zoomScale * zoomChange).coerceIn(1f, 3.5f)
                                        zoomScale = nextScale
                                        if (nextScale > 1.01f) {
                                            val maxX = containerSize.width * (nextScale - 1f) / 2f
                                            val maxY = containerSize.height * (nextScale - 1f) / 2f
                                            panX = (panX + panChange.x).coerceIn(-maxX, maxX)
                                            panY = (panY + panChange.y).coerceIn(-maxY, maxY)
                                        } else {
                                            panX = 0f
                                            panY = 0f
                                        }
                                        event.changes.forEach { it.consume() }
                                    } else if (pressedCount == 1 && zoomScale > 1.01f) {
                                        val panChange = event.calculatePan()
                                        if (panChange.x != 0f || panChange.y != 0f) {
                                            val maxX = containerSize.width * (zoomScale - 1f) / 2f
                                            val maxY = containerSize.height * (zoomScale - 1f) / 2f
                                            panX = (panX + panChange.x).coerceIn(-maxX, maxX)
                                            panY = (panY + panChange.y).coerceIn(-maxY, maxY)
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                        .graphicsLayer {
                            scaleX = zoomScale
                            scaleY = zoomScale
                            translationX = panX
                            translationY = panY
                        }

                    when (readerMode) {
                        ReaderMode.VERTICAL -> {
                            Box(modifier = zoomPanModifier, contentAlignment = Alignment.TopCenter) {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier
                                        .then(
                                            if (fitReadableWidth) Modifier.widthIn(max = 920.dp).fillMaxWidth()
                                            else Modifier.fillMaxWidth()
                                        )
                                        .fillMaxHeight()
                                        .pointerInput(readerMode) {
                                            detectTapGestures(
                                                onTap = { showHud = !showHud },
                                                onDoubleTap = {
                                                    if (zoomScale > 1.05f) resetTransform() else applyZoom(2f)
                                                },
                                            )
                                        },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    itemsIndexed(
                                        pageRequests,
                                        key = { idx, req -> "${req.cacheKey}_$idx" },
                                    ) { idx, req ->
                                        JmAsyncImage(
                                            request = req,
                                            contentDescription = "第 ${idx + 1} 页",
                                            contentScale = ContentScale.FillWidth,
                                            autoAspectRatio = true,
                                            allowRetryOnClick = true,
                                            pageLabel = "第 ${idx + 1} 页",
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    if (currentChapterIdx + 1 < args.chapters.size) {
                                        item {
                                            Box(
                                                modifier = Modifier.fillMaxWidth().padding(28.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Button(onClick = { currentChapterIdx++ }) {
                                                    Text("阅读下一话：${args.chapters[currentChapterIdx + 1].displayTitle}")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        ReaderMode.SINGLE_LTR, ReaderMode.SINGLE_RTL -> {
                            HorizontalPager(
                                state = singlePagerState,
                                reverseLayout = readerMode == ReaderMode.SINGLE_RTL,
                                modifier = zoomPanModifier.pointerInput(readerMode, containerSize) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            if (zoomScale > 1.05f) resetTransform() else applyZoom(2f)
                                        },
                                        onTap = { offset ->
                                            val w = size.width.toFloat().coerceAtLeast(1f)
                                            when {
                                                offset.x < w * 0.28f -> activeStepPage(if (readerMode == ReaderMode.SINGLE_RTL) 1 else -1)
                                                offset.x > w * 0.72f -> activeStepPage(if (readerMode == ReaderMode.SINGLE_RTL) -1 else 1)
                                                else -> showHud = !showHud
                                            }
                                        },
                                    )
                                },
                            ) { pageIdx ->
                                JmAsyncImage(
                                    request = pageRequests[pageIdx],
                                    contentDescription = "第 ${pageIdx + 1} 页",
                                    contentScale = ContentScale.Fit,
                                    allowRetryOnClick = true,
                                    pageLabel = "第 ${pageIdx + 1} 页",
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        ReaderMode.DOUBLE_PAGE -> {
                            HorizontalPager(
                                state = doublePagerState,
                                modifier = zoomPanModifier.pointerInput(readerMode, containerSize) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            if (zoomScale > 1.05f) resetTransform() else applyZoom(2f)
                                        },
                                        onTap = { offset ->
                                            val w = size.width.toFloat().coerceAtLeast(1f)
                                            when {
                                                offset.x < w * 0.28f -> activeStepPage(-1)
                                                offset.x > w * 0.72f -> activeStepPage(1)
                                                else -> showHud = !showHud
                                            }
                                        },
                                    )
                                },
                            ) { spreadIdx ->
                                val leftIdx = spreadIdx * 2
                                val rightIdx = leftIdx + 1
                                Row(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    JmAsyncImage(
                                        request = pageRequests[leftIdx],
                                        contentDescription = "第 ${leftIdx + 1} 页",
                                        contentScale = ContentScale.Fit,
                                        allowRetryOnClick = true,
                                        pageLabel = "第 ${leftIdx + 1} 页",
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                    )
                                    if (rightIdx < pageRequests.size) {
                                        JmAsyncImage(
                                            request = pageRequests[rightIdx],
                                            contentDescription = "第 ${rightIdx + 1} 页",
                                            contentScale = ContentScale.Fit,
                                            allowRetryOnClick = true,
                                            pageLabel = "第 ${rightIdx + 1} 页",
                                            modifier = Modifier.weight(1f).fillMaxHeight(),
                                        )
                                    } else {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 右下角常驻极简页码角标
        if (totalPages > 0 && !showHud) {
            Surface(
                color = Color.Black.copy(alpha = 0.58f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            ) {
                Text(
                    text = "${currentPage + 1} / $totalPages",
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        // 顶部 HUD 控制栏
        AnimatedVisibility(
            visible = showHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Surface(
                color = Color.Black.copy(alpha = 0.80f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) {
                        Icon(JmIcons.ArrowBack, contentDescription = "退出阅读", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = args.albumTitle,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val hasValidLocal = currentChapter?.id?.let { cid ->
                            args.localChapterFilesMap[cid]?.any { File(it).let { f -> f.isFile && f.length() > 0L } } == true
                        } == true
                        Text(
                            text = "${currentChapter?.displayTitle.orEmpty()} · ${if (hasValidLocal) "本地离线" else "在线流式"}",
                            color = Color.White.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                    }

                    // 缩放控制按钮
                    IconButton(onClick = { applyZoom(zoomScale - 0.25f) }) {
                        Icon(JmIcons.ZoomOut, contentDescription = "缩小", tint = Color.White)
                    }
                    TextButton(
                        onClick = { resetTransform() },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    ) {
                        Text("${(zoomScale * 100).toInt()}%", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                    IconButton(onClick = { applyZoom(zoomScale + 0.25f) }) {
                        Icon(JmIcons.ZoomIn, contentDescription = "放大", tint = Color.White)
                    }

                    if (readerMode == ReaderMode.VERTICAL && containerSize.width >= 960) {
                        TextButton(onClick = { fitReadableWidth = !fitReadableWidth }) {
                            Text(if (fitReadableWidth) "适宽" else "全宽", color = Color.White)
                        }
                    }

                    var menuExpanded by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { menuExpanded = true }) {
                            Icon(JmIcons.ViewCarousel, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(readerMode.label, color = Color.White)
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            ReaderMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text(mode.label) },
                                    onClick = {
                                        readerMode = mode
                                        resetTransform()
                                        container.updateSettings { it.copy(defaultReaderMode = mode) }
                                        menuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 底部 HUD 进度条 & 切话栏
        AnimatedVisibility(
            visible = showHud && totalPages > 0,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Surface(
                color = Color.Black.copy(alpha = 0.80f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TextButton(
                            enabled = currentChapterIdx > 0,
                            onClick = { currentChapterIdx-- },
                        ) { Text("上一话") }

                        Slider(
                            value = currentPage.toFloat().coerceIn(0f, (totalPages - 1).coerceAtLeast(1).toFloat()),
                            onValueChange = { value ->
                                activeJumpToPage(value.toInt())
                            },
                            valueRange = 0f..(totalPages - 1).coerceAtLeast(1).toFloat(),
                            modifier = Modifier.weight(1f),
                        )

                        TextButton(
                            enabled = currentChapterIdx + 1 < args.chapters.size,
                            onClick = { currentChapterIdx++ },
                        ) { Text("下一话") }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "第 ${currentPage + 1} / $totalPages 页",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Text(
                            text = "双击/Ctrl+滚轮 缩放 · ←/→/空格 翻页 · Esc 返回",
                            color = Color.White.copy(alpha = 0.6f),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}
