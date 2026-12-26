package com.jmcomic.kmp.core.storage

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

actual object PlatformPaths {
    @Volatile
    private var usingPrivateFallback: Boolean = false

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
        val publicDownloads = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "JMComic",
        )
        val canWritePublic = runCatching {
            if (!publicDownloads.exists()) publicDownloads.mkdirs()
            val probe = File(publicDownloads, ".jm_write_probe")
            probe.writeText("ok")
            probe.delete()
            true
        }.getOrDefault(false)

        return if (canWritePublic) {
            usingPrivateFallback = false
            publicDownloads
        } else {
            usingPrivateFallback = true
            val fallback = context.getExternalFilesDir("JMComic") ?: File(context.filesDir, "JMComic")
            if (!fallback.exists()) fallback.mkdirs()
            fallback
        }
    }

    actual fun databasePath(): String = "jmcomic.db"

    actual fun openFolder(dir: File): Boolean = runCatching {
        val context = AndroidCoreContext.requireContext()
        val target = if (dir.isFile) dir.parentFile ?: dir else dir
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val uri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
            }.getOrNull()
            if (uri != null) {
                setDataAndType(uri, "*/*")
            } else {
                setDataAndType(android.net.Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload%2FJMComic"), "vnd.android.document/directory")
            }
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    actual fun pickDownloadDirectory(currentPath: String): String? {
        // Android 15 默认采用 Download/JMComic（公共目录或私有目录 + MediaStore 自动同步），暂不弹桌面 JFileChooser
        return null
    }

    actual fun publishToPublicDownloads(sourceFile: File, relativeSubDir: String, mimeType: String) {
        if (!usingPrivateFallback || !sourceFile.isFile) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val context = AndroidCoreContext.requireContext()
            val resolver = context.contentResolver
            val normalizedRel = "Download/JMComic/${relativeSubDir.trim('/').replace('\\', '/')}/"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, sourceFile.name)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, normalizedRel)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { it.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
    }

    actual fun copyToClipboard(text: String) {
        runCatching {
            val context = AndroidCoreContext.requireContext()
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("JMComic", text))
        }
    }
}
