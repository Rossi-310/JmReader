package com.jmcomic.kmp.core

import com.jmcomic.kmp.core.crypto.JmCrypto
import com.jmcomic.kmp.core.model.*
import com.jmcomic.kmp.core.storage.JmDiskCache
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JmDiskCacheTest {
    @Test
    fun typedJsonAndImageRoundTrip() {
        val dir = Files.createTempDirectory("jm_cache_rt").toFile()
        try {
            val cache = JmDiskCache(dir, initialMaxBytes = 1024L * 1024L)
            val page = CachedAlbumPage(
                items = listOf(AlbumSummary(id = "123", name = "测试本子", author = "作者")),
                hasMore = true,
                currentPage = 1,
            )
            cache.putJson("discover:latest", page)
            assertEquals(page, cache.getJson<CachedAlbumPage>("discover:latest"))

            val detail = AlbumDetail(
                id = "123",
                name = "详情标题",
                chapters = listOf(ChapterSummary(id = "456", index = 1, name = "第1话")),
            )
            cache.putJson("album_detail:123", detail)
            assertEquals(detail, cache.getJson<AlbumDetail>("album_detail:123"))

            val chapter = ChapterDetail(
                id = "456",
                albumId = "123",
                name = "第1话",
                sort = 1,
                scrambleId = 220980,
                images = listOf(PageImageRef(0, "00001.webp")),
            )
            cache.putJson("chapter_detail:456", chapter)
            assertEquals(chapter, cache.getJson<ChapterDetail>("chapter_detail:456"))

            val imgBytes = ByteArray(128) { it.toByte() }
            cache.putImageBytes("cover_123_3x4", imgBytes)
            assertContentEquals(imgBytes, cache.getImageBytes("cover_123_3x4"))

            val stats = cache.refreshStats()
            assertEquals(3, stats.apiEntryCount)
            assertEquals(1, stats.imageEntryCount)
            assertTrue(stats.totalBytes > 0L)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unifiedLruEvictsOldestEntriesAcrossApiAndImages() {
        val dir = Files.createTempDirectory("jm_cache_lru").toFile()
        try {
            val cache = JmDiskCache(dir, initialMaxBytes = 1024L)
            val now = System.currentTimeMillis()

            // 写入 3 个各约 420B 的条目（总和 > 1024B）
            val img1 = ByteArray(420) { 1 }
            val img2 = ByteArray(420) { 2 }
            val apiPayload = "x".repeat(380)

            cache.putImageBytes("img_oldest_touched", img1)
            File(cache.imageDir, JmCrypto.md5Hex("img_oldest_touched")).setLastModified(now - 300_000L)

            cache.putRawApiJson("api_middle", apiPayload)
            File(cache.apiDir, "${JmCrypto.md5Hex("api_middle")}.json").setLastModified(now - 200_000L)

            // 模拟重新访问 img_oldest_touched，LRU 时间戳刷新为最新
            assertNotNull(cache.getImageBytes("img_oldest_touched"))

            // 写入第三个大条目触发淘汰（目标回落至 90% = 921B，最老的 api_middle 应被淘汰）
            val img3 = ByteArray(420) { 3 }
            cache.putImageBytes("img_newest", img3)

            assertNull(cache.getRawApiJson("api_middle"))
            assertNotNull(cache.getImageBytes("img_oldest_touched"))
            assertNotNull(cache.getImageBytes("img_newest"))
            assertTrue(cache.refreshStats().totalBytes <= 1024L)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun shrinkingMaxSizeEvictsImmediatelyBelowNewLimit() {
        val dir = Files.createTempDirectory("jm_cache_shrink").toFile()
        try {
            val cache = JmDiskCache(dir, initialMaxBytes = 4096L)
            val now = System.currentTimeMillis()
            repeat(5) { idx ->
                val key = "img_$idx"
                cache.putImageBytes(key, ByteArray(500) { idx.toByte() })
                File(cache.imageDir, JmCrypto.md5Hex(key)).setLastModified(now - (5 - idx) * 60_000L)
            }
            assertEquals(2500L, cache.refreshStats().totalBytes)

            cache.setMaxSizeBytes(1200L)
            val stats = cache.refreshStats()
            assertTrue(stats.totalBytes <= 1200L, "Expected <= 1200 bytes after shrink, got ${stats.totalBytes}")
            assertNull(cache.getImageBytes("img_0"))
            assertNull(cache.getImageBytes("img_1"))
            assertNotNull(cache.getImageBytes("img_4"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun selectiveApiClearAndFullClearResetStats() {
        val dir = Files.createTempDirectory("jm_cache_clear").toFile()
        try {
            val cache = JmDiskCache(dir, initialMaxBytes = 1024L * 1024L)
            cache.putRawApiJson("k1", """{"ok":true}""")
            cache.putImageBytes("i1", ByteArray(256) { 7 })

            val afterApiClear = cache.clearApiCache()
            assertEquals(0, afterApiClear.apiEntryCount)
            assertEquals(0L, afterApiClear.apiBytes)
            assertEquals(1, afterApiClear.imageEntryCount)
            assertNull(cache.getRawApiJson("k1"))
            assertNotNull(cache.getImageBytes("i1"))

            val afterFullClear = cache.clearAll()
            assertEquals(0L, afterFullClear.totalBytes)
            assertEquals(0, afterFullClear.apiEntryCount)
            assertEquals(0, afterFullClear.imageEntryCount)
        } finally {
            dir.deleteRecursively()
        }
    }
}
