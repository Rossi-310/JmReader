package com.jmcomic.kmp.core.storage

import java.io.File

expect object PlatformPaths {
    fun appDataDir(): File
    fun cacheDir(): File
    fun defaultDownloadDir(): File
    fun resolveEffectiveDownloadRoot(configuredPath: String): String
    fun ensureHiddenFromMediaScan(dir: File)
    fun databasePath(): String
    fun openFolder(dir: File): Boolean
    fun pickDownloadDirectory(currentPath: String): String?
    /**
     * 当下载落盘在应用私有目录时（如 Android 严格 Scoped Storage ROM），
     * 可将文件同步镜像至系统公共 Download/JMComic/<relativeSubDir> 目录。
     */
    fun publishToPublicDownloads(sourceFile: File, relativeSubDir: String, mimeType: String)
    fun copyToClipboard(text: String)
}
