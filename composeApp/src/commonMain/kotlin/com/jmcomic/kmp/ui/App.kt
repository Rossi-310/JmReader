package com.jmcomic.kmp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import com.jmcomic.kmp.ui.components.JmIcons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.jmcomic.kmp.core.model.ChapterSummary
import com.jmcomic.kmp.core.model.LocalAlbumEntry
import com.jmcomic.kmp.ui.screens.*
import com.jmcomic.kmp.ui.theme.JmComicTheme

private enum class MainDestination(val label: String, val icon: ImageVector) {
    DISCOVER("发现", JmIcons.Explore),
    DOWNLOADS("下载", JmIcons.Download),
    LIBRARY("书架", JmIcons.LibraryBooks),
    SETTINGS("我的", JmIcons.Settings),
}

private data class AlbumStackEntry(
    val albumId: String,
    val entryId: Long,
)

@Composable
fun JMComicApp(
    container: AppContainer,
    onRegisterBackHandler: ((() -> Boolean)?) -> Unit = {},
) {
    CompositionLocalProvider(LocalAppContainer provides container) {
        val settings by container.settingsFlow.collectAsState()
        val activeDownloadCount by container.downloadEngine.activeCountFlow.collectAsState()

        var currentTab by remember { mutableStateOf(MainDestination.DISCOVER) }
        val albumStack = remember { mutableStateListOf<AlbumStackEntry>() }
        var nextAlbumEntryId by remember { mutableStateOf(1L) }
        val refreshedAlbumEntryIds = remember { mutableSetOf<Long>() }
        var readerArgs by remember { mutableStateOf<ReaderLaunchArgs?>(null) }
        var pendingTagSearch by remember { mutableStateOf<String?>(null) }

        fun pushAlbum(id: String) {
            albumStack.add(AlbumStackEntry(albumId = id, entryId = nextAlbumEntryId++))
        }

        fun popAlbum() {
            if (albumStack.isNotEmpty()) {
                val removed = albumStack.removeAt(albumStack.lastIndex)
                refreshedAlbumEntryIds.remove(removed.entryId)
            }
        }

        fun clearAlbumStack() {
            albumStack.forEach { refreshedAlbumEntryIds.remove(it.entryId) }
            albumStack.clear()
        }

        // 给 Android 系统返回手势注册回调
        DisposableEffect(Unit) {
            onRegisterBackHandler {
                when {
                    readerArgs != null -> { readerArgs = null; true }
                    albumStack.isNotEmpty() -> { popAlbum(); true }
                    currentTab != MainDestination.DISCOVER -> { currentTab = MainDestination.DISCOVER; true }
                    else -> false
                }
            }
            onDispose { onRegisterBackHandler(null) }
        }

        fun openLocalAlbumInReader(entry: LocalAlbumEntry) {
            val savedProg = container.getReadingProgress(entry.albumId)
            val chapters = entry.chapters.map {
                ChapterSummary(id = it.chapterId, index = it.index, name = it.title)
            }
            val startChIdx = savedProg?.let { p -> chapters.indexOfFirst { it.id == p.chapterId }.takeIf { it >= 0 } } ?: 0
            val startPage = if (savedProg != null && chapters.getOrNull(startChIdx)?.id == savedProg.chapterId) savedProg.pageIndex else 0
            val existingLocalMap = entry.chapters.mapNotNull { ch ->
                val validFiles = ch.pageFiles.filter { path ->
                    java.io.File(path).let { f -> f.isFile && f.length() > 0L }
                }
                if (validFiles.isNotEmpty()) ch.chapterId to validFiles else null
            }.toMap()
            readerArgs = ReaderLaunchArgs(
                albumId = entry.albumId,
                albumTitle = entry.title,
                chapters = chapters,
                initialChapterIndex = startChIdx,
                initialPage = startPage,
                localChapterFilesMap = existingLocalMap,
            )
        }

        JmComicTheme(darkTheme = settings.darkTheme) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                val activeReader = readerArgs
                if (activeReader != null) {
                    ReaderScreen(
                        args = activeReader,
                        onClose = { readerArgs = null },
                    )
                } else {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val isWideLayout = maxWidth >= 840.dp

                        val contentPane: @Composable () -> Unit = {
                            val topAlbum = albumStack.lastOrNull()
                            if (topAlbum != null) {
                                AlbumDetailScreen(
                                    albumId = topAlbum.albumId,
                                    entryKey = topAlbum.entryId,
                                    revalidateOnOpen = topAlbum.entryId !in refreshedAlbumEntryIds,
                                    onRevalidateConsumed = { refreshedAlbumEntryIds.add(topAlbum.entryId) },
                                    onBack = { popAlbum() },
                                    onSearchTag = { tag ->
                                        clearAlbumStack()
                                        pendingTagSearch = tag
                                        currentTab = MainDestination.DISCOVER
                                    },
                                    onOpenAlbum = { id -> pushAlbum(id) },
                                    onOpenReader = { album, chapter, startPage ->
                                        val idx = album.chapters.indexOfFirst { it.id == chapter.id }.coerceAtLeast(0)
                                        val local = container.database.getLocalAlbum(album.id)
                                        val existingLocalMap = local?.chapters?.mapNotNull { ch ->
                                            val validFiles = ch.pageFiles.filter { path ->
                                                java.io.File(path).let { f -> f.isFile && f.length() > 0L }
                                            }
                                            if (validFiles.isNotEmpty()) ch.chapterId to validFiles else null
                                        }?.toMap().orEmpty()
                                        readerArgs = ReaderLaunchArgs(
                                            albumId = album.id,
                                            albumTitle = album.name,
                                            chapters = album.chapters,
                                            initialChapterIndex = idx,
                                            initialPage = startPage,
                                            localChapterFilesMap = existingLocalMap,
                                        )
                                    },
                                    onGoDownloads = {
                                        clearAlbumStack()
                                        currentTab = MainDestination.DOWNLOADS
                                    },
                                )
                            } else {
                                when (currentTab) {
                                    MainDestination.DISCOVER -> DiscoverScreen(
                                        externalSearchQuery = pendingTagSearch,
                                        onExternalSearchConsumed = { pendingTagSearch = null },
                                        onOpenAlbum = { id -> pushAlbum(id) },
                                    )
                                    MainDestination.DOWNLOADS -> DownloadScreen(
                                        onOpenLocalReader = ::openLocalAlbumInReader,
                                        onOpenAlbumDetail = { id -> pushAlbum(id) },
                                    )
                                    MainDestination.LIBRARY -> LibraryScreen(
                                        onOpenLocalReader = ::openLocalAlbumInReader,
                                        onOpenAlbumDetail = { id -> pushAlbum(id) },
                                    )
                                    MainDestination.SETTINGS -> SettingsScreen(
                                        onOpenAlbum = { id -> pushAlbum(id) },
                                    )
                                }
                            }
                        }

                        if (isWideLayout) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(WindowInsets.safeDrawing)
                                    .consumeWindowInsets(WindowInsets.safeDrawing),
                            ) {
                                NavigationRail(
                                    containerColor = MaterialTheme.colorScheme.surface,
                                ) {
                                    Spacer(Modifier.height(12.dp))
                                    MainDestination.entries.forEach { dest ->
                                        NavigationRailItem(
                                            selected = currentTab == dest && albumStack.isEmpty(),
                                            onClick = {
                                                clearAlbumStack()
                                                currentTab = dest
                                            },
                                            icon = {
                                                if (dest == MainDestination.DOWNLOADS && activeDownloadCount > 0) {
                                                    BadgedBox(badge = { Badge { Text("$activeDownloadCount") } }) {
                                                        Icon(dest.icon, contentDescription = dest.label)
                                                    }
                                                } else {
                                                    Icon(dest.icon, contentDescription = dest.label)
                                                }
                                            },
                                            label = { Text(dest.label) },
                                        )
                                    }
                                }
                                VerticalDivider()
                                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                    contentPane()
                                }
                            }
                        } else {
                            Scaffold(
                                modifier = Modifier.fillMaxSize(),
                                contentWindowInsets = WindowInsets.safeDrawing,
                                bottomBar = {
                                    if (albumStack.isEmpty()) {
                                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                                            MainDestination.entries.forEach { dest ->
                                                NavigationBarItem(
                                                    selected = currentTab == dest,
                                                    onClick = { currentTab = dest },
                                                    icon = {
                                                        if (dest == MainDestination.DOWNLOADS && activeDownloadCount > 0) {
                                                            BadgedBox(badge = { Badge { Text("$activeDownloadCount") } }) {
                                                                Icon(dest.icon, contentDescription = dest.label)
                                                            }
                                                        } else {
                                                            Icon(dest.icon, contentDescription = dest.label)
                                                        }
                                                    },
                                                    label = { Text(dest.label) },
                                                )
                                            }
                                        }
                                    }
                                },
                            ) { innerPadding ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(innerPadding)
                                        .consumeWindowInsets(innerPadding),
                                ) {
                                    contentPane()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
