package com.jmcomic.kmp.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import com.jmcomic.kmp.ui.components.JmIcons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jmcomic.kmp.core.model.AlbumSummary
import com.jmcomic.kmp.core.model.LocalAlbumEntry
import com.jmcomic.kmp.core.storage.PlatformPaths
import com.jmcomic.kmp.ui.LocalAppContainer
import com.jmcomic.kmp.ui.components.AlbumGridCard
import com.jmcomic.kmp.ui.components.EmptyStateBox
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun LibraryScreen(
    onOpenLocalReader: (LocalAlbumEntry) -> Unit,
    onOpenAlbumDetail: (String) -> Unit,
) {
    val container = LocalAppContainer.current
    val library by container.downloadEngine.localLibraryFlow.collectAsState()
    val progressMap by container.readingProgressFlow.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var filterText by remember { mutableStateOf("") }
    var selectedForMenu by remember { mutableStateOf<LocalAlbumEntry?>(null) }

    val filtered = remember(library, filterText) {
        val q = filterText.trim().lowercase()
        if (q.isEmpty()) library
        else library.filter { entry ->
            entry.title.lowercase().contains(q) ||
                entry.albumId.contains(q) ||
                entry.author.lowercase().contains(q) ||
                entry.tags.any { it.lowercase().contains(q) }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("本地书架 (${filtered.size})", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.weight(1f))
                OutlinedTextField(
                    value = filterText,
                    onValueChange = { filterText = it },
                    placeholder = { Text("筛选书名 / 车号 / 标签") },
                    leadingIcon = { Icon(JmIcons.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.widthIn(max = 280.dp),
                )
            }

            if (filtered.isEmpty()) {
                EmptyStateBox(
                    title = "本地书架为空",
                    subtitle = "下载完成的本子会自动出现在这里，支持离线秒开阅读与 GIF 动图播放",
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 160.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(filtered, key = { it.albumId }) { entry ->
                        val prog = progressMap[entry.albumId]
                        val badge = if (prog != null) "P${prog.pageIndex + 1}" else "${entry.pageCount}P"
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            AlbumGridCard(
                                album = AlbumSummary(
                                    id = entry.albumId,
                                    name = entry.title,
                                    author = entry.author,
                                    tags = entry.tags,
                                ),
                                onClick = { onOpenLocalReader(entry) },
                                badgeText = badge,
                                localCoverPath = entry.coverPath.takeIf { it.isNotBlank() && File(it).isFile },
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                TextButton(
                                    onClick = { onOpenAlbumDetail(entry.albumId) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text("详情", style = MaterialTheme.typography.labelMedium)
                                }
                                IconButton(
                                    onClick = { selectedForMenu = entry },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(JmIcons.MoreVert, contentDescription = "更多", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedForMenu?.let { entry ->
        AlertDialog(
            onDismissRequest = { selectedForMenu = null },
            title = { Text(entry.title, maxLines = 2) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("车号: JM${entry.albumId}", style = MaterialTheme.typography.bodySmall)
                    Text("目录: ${entry.rootDir}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    PlatformPaths.openFolder(File(entry.rootDir))
                    selectedForMenu = null
                }) { Text("打开目录") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        onOpenAlbumDetail(entry.albumId)
                        selectedForMenu = null
                    }) { Text("查看详情") }
                    TextButton(onClick = {
                        container.downloadEngine.deleteLocalAlbum(entry.albumId, deleteFiles = true)
                        selectedForMenu = null
                    }) { Text("删除本地文件", color = MaterialTheme.colorScheme.error) }
                }
            },
        )
    }
}
