package com.jmcomic.kmp.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import com.jmcomic.kmp.ui.AppContainer
import com.jmcomic.kmp.ui.JMComicApp
import java.awt.Dimension

private class SimpleBadgeIconPainter(
    private val color: Color = Color(0xFFFF7A2F),
) : Painter() {
    override val intrinsicSize: Size = Size(64f, 64f)
    override fun DrawScope.onDraw() {
        drawRoundRect(
            color = color,
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(16f, 16f),
        )
        drawCircle(
            color = Color.White,
            radius = size.minDimension * 0.24f,
        )
    }
}

fun main() {
    val container = AppContainer()

    application {
        var windowVisible by remember { mutableStateOf(true) }
        val activeDownloads by container.downloadEngine.activeCountFlow.collectAsState()
        val settings by container.settingsFlow.collectAsState()
        val trayIcon = remember { SimpleBadgeIconPainter() }

        Tray(
            icon = trayIcon,
            tooltip = if (activeDownloads > 0) "JMComic - 正在下载 $activeDownloads 个任务" else "JMComic 下载阅读器",
            onAction = { windowVisible = true },
            menu = {
                Item("显示主界面", onClick = { windowVisible = true })
                Separator()
                Item(
                    text = "退出程序",
                    onClick = {
                        container.shutdown()
                        exitApplication()
                    },
                )
            },
        )

        if (windowVisible) {
            val windowState = rememberWindowState(size = DpSize(1280.dp, 840.dp))
            Window(
                onCloseRequest = {
                    if (activeDownloads > 0 && settings.minimizeToTrayOnClose) {
                        windowVisible = false
                    } else {
                        container.shutdown()
                        exitApplication()
                    }
                },
                state = windowState,
                title = "JMComic KMP - 下载与阅读器",
                icon = trayIcon,
            ) {
                LaunchedEffect(Unit) {
                    window.minimumSize = Dimension(880, 600)
                }
                JMComicApp(container = container)
            }
        }
    }
}
