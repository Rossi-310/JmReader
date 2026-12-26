package com.jmcomic.kmp.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import com.jmcomic.kmp.ui.components.JmIcons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jmcomic.kmp.core.model.DownloadAlbumTask
import com.jmcomic.kmp.core.model.DownloadStatus
import com.jmcomic.kmp.core.model.LocalAlbumEntry
import com.jmcomic.kmp.core.storage.PlatformPaths
import com.jmcomic.kmp.ui.LocalAppContainer
import com.jmcomic.kmp.ui.components.EmptyStateBox
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun DownloadScreen(
    onOpenLocalReader: (LocalAlbumEntry) -> Unit,
    onOpenAlbumDetail: (String) -> Unit,
) {
    val container = LocalAppContainer.current
    val tasks by container.downloadEngine.tasksFlow.collectAsState()
    val localLibrary by container.downloadEngine.localLibraryFlow.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf(0) } // 0 = 队列中, 1 = 已完成

    val activeTasks = remember(tasks) { tasks.filter { it.status != DownloadStatus.COMPLETED } }
    val doneTasks = remember(tasks) { tasks.filter { it.status == DownloadStatus.COMPLETED } }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("下载中心", style = MaterialTheme.typography.headlineSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { container.downloadEngine.pauseAll() }) {
                        Icon(JmIcons.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("全部暂停")
                    }
                    Button(onClick = { container.downloadEngine.resumeAll() }) {
                        Icon(JmIcons.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("全部继续")
                    }
                }
            }

            TabRow(selectedTabIndex = activeTab) {
                Tab(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    text = { Text("下载队列 (${activeTasks.size})") },
                )
                Tab(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    text = { Text("已完成 (${doneTasks.size})") },
                )
            }

            val list = if (activeTab == 0) activeTasks else doneTasks
            if (list.isEmpty()) {
                EmptyStateBox(
                    title = if (activeTab == 0) "当前没有进行中的下载任务" else "还没有已完成的下载",
                    subtitle = "在任意本子详情页点击「整本下载」即可下载原图到本地书架，支持离线阅读与 GIF 动图播放",
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(list, key = { it.albumId }) { task ->
                        val localEntry = localLibrary.firstOrNull { it.albumId == task.albumId }
                        DownloadTaskCard(
                            task = task,
                            onPause = { container.downloadEngine.pauseTask(task.albumId) },
                            onResume = { container.downloadEngine.resumeTask(task.albumId) },
                            onDelete = { container.downloadEngine.cancelAndDeleteTask(task.albumId, deleteFiles = false) },
                            onOpenFolder = {
                                val ok = PlatformPaths.openFolder(File(task.outputDir))
                                if (!ok) scope.launch { snackbarHostState.showSnackbar("目录: ${task.outputDir}") }
                            },
                            onRead = {
                                if (localEntry != null) onOpenLocalReader(localEntry)
                                else onOpenAlbumDetail(task.albumId)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadTaskCard(
    task: DownloadAlbumTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
    onOpenFolder: () -> Unit,
    onRead: () -> Unit,
) {
    val statusText = when (task.status) {
        DownloadStatus.QUEUED -> "等待中"
        DownloadStatus.DOWNLOADING -> "正在下载图片..."
        DownloadStatus.PAUSED -> "已暂停"
        DownloadStatus.COMPLETED -> "已完成"
        DownloadStatus.FAILED -> "下载失败"
    }
    val progress = if (task.totalPages > 0) {
        (task.downloadedPages.toFloat() / task.totalPages.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "JM${task.albumId} · $statusText · ${task.downloadedPages}/${task.totalPages.coerceAtLeast(task.downloadedPages)} 页",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (task.status == DownloadStatus.FAILED) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(JmIcons.DeleteOutline, contentDescription = "移除任务")
                }
            }

            LinearProgressIndicator(
                progress = { if (task.status == DownloadStatus.COMPLETED) 1f else progress },
                modifier = Modifier.fillMaxWidth(),
            )

            if (task.errorMessage.isNotBlank()) {
                Text(
                    text = task.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (task.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                        OutlinedButton(onClick = onPause) {
                            Icon(JmIcons.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("暂停")
                        }
                    }
                    DownloadStatus.PAUSED, DownloadStatus.FAILED -> {
                        Button(onClick = onResume) {
                            Icon(JmIcons.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (task.status == DownloadStatus.FAILED) "重试" else "继续")
                        }
                    }
                    DownloadStatus.COMPLETED -> {
                        Button(onClick = onRead) {
                            Icon(JmIcons.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("阅读")
                        }
                    }
                }

                OutlinedButton(onClick = onOpenFolder) {
                    Icon(JmIcons.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("目录")
                }
            }
        }
    }
}
