package com.jmcomic.kmp.core.storage

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Environment
import androidx.core.content.FileProvider
import java.io.File

actual object PlatformPaths {
    actual fun appDataDir(): File {
        val dir = AndroidCoreContext.requireContext().filesDir
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    actual fun cacheDir(): File {
        val dir = File(AndroidCoreContext.requireContext().cacheDir, "jmcomic_images")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    actual fun defaultDownloadDir(): File {
        val context = AndroidCoreContext.requireContext()
        val privateDir = context.getExternalFilesDir("JMComic") ?: File(context.filesDir, "JMComic")
        ensureHiddenFromMediaScan(privateDir)
        return privateDir
    }

    actual fun resolveEffectiveDownloadRoot(configuredPath: String): String {
        val trimmed = configuredPath.trim()
        val legacyPublicPath = runCatching {
            File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "JMComic",
            ).absolutePath
        }.getOrNull()

        val normalized = trimmed.replace('\\', '/').trimEnd('/')
        val isLegacyPublic = trimmed.isBlank() ||
            (legacyPublicPath != null && normalized.equals(legacyPublicPath.replace('\\', '/').trimEnd('/'), ignoreCase = true)) ||
            normalized.endsWith("/Download/JMComic", ignoreCase = true)

        return if (isLegacyPublic) {
            defaultDownloadDir().absolutePath
        } else {
            val target = File(trimmed)
            ensureHiddenFromMediaScan(target)
            target.absolutePath
        }
    }

    actual fun ensureHiddenFromMediaScan(dir: File) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val nomedia = File(dir, ".nomedia")
            if (!nomedia.exists()) {
                nomedia.createNewFile()
            }
        }
    }

    actual fun databasePath(): String = "jmcomic.db"

    actual fun openFolder(dir: File): Boolean = runCatching {
        val context = AndroidCoreContext.requireContext()
        val target = if (dir.isFile) dir.parentFile ?: dir else dir
        if (!target.exists()) target.mkdirs()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setDataAndType(uri, "*/*")
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    actual fun pickDownloadDirectory(currentPath: String): String? {
        // Android 端固定保存在应用外部私有目录（Android/data/<pkg>/files/JMComic + .nomedia），避免出现在相册与最近文件
        return null
    }

    actual fun publishToPublicDownloads(sourceFile: File, relativeSubDir: String, mimeType: String) {
        // Android 端已停用向系统公共 Download / MediaStore 镜像写入，防止下载的图片出现在相册与文件管理最近文件中
    }

    actual fun copyToClipboard(text: String) {
        runCatching {
            val context = AndroidCoreContext.requireContext()
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("JMComic", text))
        }
    }
}
