package com.jmcomic.kmp.core

import com.jmcomic.kmp.core.model.*
import com.jmcomic.kmp.core.storage.createJmDatabase
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class JmDatabaseTest {
    @Test
    fun persistsTasksLibraryProgressAndSettings() {
        val tempDir = Files.createTempDirectory("jm_db_test").toFile()
        val dbFile = File(tempDir, "test.db")
        val db = createJmDatabase(dbFile.absolutePath)
        try {
            val task = DownloadAlbumTask(
                albumId = "350234",
                title = "测试漫画",
                status = DownloadStatus.COMPLETED,
                totalPages = 10,
                downloadedPages = 10,
                outputDir = tempDir.absolutePath,
                updatedAt = 1000L,
            )
            db.upsertDownloadTask(task)
            assertEquals(1, db.getAllDownloadTasks().size)
            assertEquals("350234", db.getAllDownloadTasks().first().albumId)

            val lib = LocalAlbumEntry(
                albumId = "350234",
                title = "测试漫画",
                rootDir = tempDir.absolutePath,
                pageCount = 10,
                downloadedAt = 2000L,
            )
            db.upsertLocalAlbum(lib)
            assertNotNull(db.getLocalAlbum("350234"))

            val progress = ReadingProgress(
                albumId = "350234",
                chapterId = "350234",
                chapterIndex = 1,
                pageIndex = 5,
                totalPages = 10,
                updatedAt = 3000L,
            )
            db.upsertReadingProgress(progress)
            assertEquals(5, db.getReadingProgress("350234")?.pageIndex)

            val cases = listOf(
                ProxyConfig(ProxyMode.NONE, "127.0.0.1", 7890),
                ProxyConfig(ProxyMode.SYSTEM, "127.0.0.1", 7890),
                ProxyConfig(ProxyMode.HTTP, "192.168.1.10", 7891),
                ProxyConfig(ProxyMode.SOCKS5, "10.0.0.2", 10808),
            )
            for (proxy in cases) {
                val settings = AppSettings(
                    proxy = proxy,
                )
                db.saveSettings(settings)
                val loaded = db.loadSettings()
                assertNotNull(loaded)
                assertEquals(proxy, loaded.proxy)
                assertEquals(1024, loaded.maxCacheSizeMb)
            }

            db.saveSettings(AppSettings(maxCacheSizeMb = 2048))
            assertEquals(2048, db.loadSettings()?.maxCacheSizeMb)

            // 兼容旧版 v1.1.0 SQLite 中遗留的 PDF 字段 JSON
            val legacyJson = """{"autoExportChapterPdf":true,"autoExportAlbumMergedPdf":true,"maxCacheSizeMb":512}"""
            val parsedLegacy = Json { ignoreUnknownKeys = true }.decodeFromString<AppSettings>(legacyJson)
            assertEquals(512, parsedLegacy.maxCacheSizeMb)
        } finally {
            db.close()
            tempDir.deleteRecursively()
        }
    }
}
