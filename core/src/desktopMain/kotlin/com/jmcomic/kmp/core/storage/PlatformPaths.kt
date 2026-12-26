package com.jmcomic.kmp.core.storage

import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import javax.swing.JFileChooser
import javax.swing.SwingUtilities

actual object PlatformPaths {
    actual fun appDataDir(): File {
        val localAppData = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
        val base = if (localAppData != null) {
            File(localAppData, "JMComic")
        } else {
            File(System.getProperty("user.home"), ".jmcomic")
        }
        if (!base.exists()) base.mkdirs()
        return base
    }

    actual fun cacheDir(): File {
        val dir = File(appDataDir(), "cache")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    actual fun defaultDownloadDir(): File {
        val dir = File(System.getProperty("user.home"), "Downloads/JMComic")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    actual fun resolveEffectiveDownloadRoot(configuredPath: String): String =
        configuredPath.trim().ifBlank { defaultDownloadDir().absolutePath }

    actual fun ensureHiddenFromMediaScan(dir: File) = Unit

    actual fun databasePath(): String = File(appDataDir(), "jmcomic.db").absolutePath

    actual fun openFolder(dir: File): Boolean = runCatching {
        val target = if (dir.isFile) dir.parentFile ?: dir else dir
        if (!target.exists()) target.mkdirs()
        if (Desktop.isDesktopSupported()) {
            Desktop.getDesktop().open(target)
            true
        } else {
            ProcessBuilder("explorer.exe", target.absolutePath).start()
            true
        }
    }.getOrDefault(false)

    actual fun pickDownloadDirectory(currentPath: String): String? {
        var result: String? = null
        val block = {
            val chooser = JFileChooser().apply {
                dialogTitle = "选择 JMComic 下载目录"
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                isAcceptAllFileFilterUsed = false
                val startDir = File(currentPath)
                if (startDir.exists()) currentDirectory = startDir
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                result = chooser.selectedFile?.absolutePath
            }
        }
        if (SwingUtilities.isEventDispatchThread()) {
            block()
        } else {
            runCatching { SwingUtilities.invokeAndWait(block) }
        }
        return result
    }

    actual fun publishToPublicDownloads(sourceFile: File, relativeSubDir: String, mimeType: String) {
        // Windows 桌面端直接写入用户可见下载目录，无需镜像
    }

    actual fun copyToClipboard(text: String) {
        runCatching {
            val selection = StringSelection(text)
            Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
        }
    }
}
