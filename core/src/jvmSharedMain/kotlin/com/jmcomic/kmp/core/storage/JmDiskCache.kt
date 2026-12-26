package com.jmcomic.kmp.core.storage

import com.jmcomic.kmp.core.crypto.JmCrypto
import com.jmcomic.kmp.core.model.CacheEnvelope
import com.jmcomic.kmp.core.model.CacheStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicLong

/**
 * 统一 LRU 磁盘缓存引擎：
 * - `api/`：页面列表、热门标签、每周必看元数据、本子详情、评论、章节详情等 JSON 缓存（CacheEnvelope）
 * - `images/`：封面图与解混淆后的章节页图片字节缓存
 *
 * 两个子目录共享同一总容量上限（默认 1 GB），按文件 lastModified 做统一 LRU 淘汰。
 */
class JmDiskCache(
    private val cacheRootDir: File,
    initialMaxBytes: Long = DEFAULT_MAX_BYTES,
) {
    val apiDir: File = File(cacheRootDir, "api")
    val imageDir: File = File(cacheRootDir, "images")

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var maxBytes: Long = initialMaxBytes.coerceAtLeast(MIN_MAX_BYTES)

    private val evictLock = Any()
    private val trackedTotalBytes = AtomicLong(-1L)

    private val _statsFlow = MutableStateFlow(CacheStats(maxBytes = maxBytes))
    val statsFlow: StateFlow<CacheStats> = _statsFlow.asStateFlow()

    init {
        if (!apiDir.exists()) apiDir.mkdirs()
        if (!imageDir.exists()) imageDir.mkdirs()
    }

    fun getMaxSizeBytes(): Long = maxBytes

    fun setMaxSizeBytes(newMaxBytes: Long) {
        val clamped = newMaxBytes.coerceAtLeast(MIN_MAX_BYTES)
        maxBytes = clamped
        synchronized(evictLock) {
            evictIfNeededLocked(forceStrict = true)
        }
    }

    fun getRawApiJson(key: String): Pair<String, Long>? {
        val file = apiFileFor(key)
        if (!file.isFile || file.length() <= 0L) return null
        return try {
            val envelope = json.decodeFromString<CacheEnvelope>(file.readText(Charsets.UTF_8))
            touchThrottled(file)
            envelope.payloadJson to envelope.updatedAt
        } catch (_: Exception) {
            val removed = file.length()
            if (file.delete()) adjustTrackedBytes(-removed)
            null
        }
    }

    fun putRawApiJson(key: String, payloadJson: String) {
        val file = apiFileFor(key)
        val envelope = CacheEnvelope(
            key = key,
            updatedAt = System.currentTimeMillis(),
            payloadJson = payloadJson,
        )
        val bytes = json.encodeToString(envelope).toByteArray(Charsets.UTF_8)
        writeAtomically(file, bytes, apiDir)
    }

    inline fun <reified T> getJson(key: String): T? {
        val (payload, _) = getRawApiJson(key) ?: return null
        return runCatching { json.decodeFromString<T>(payload) }.getOrNull()
    }

    inline fun <reified T> putJson(key: String, value: T) {
        val payload = runCatching { json.encodeToString(value) }.getOrNull() ?: return
        putRawApiJson(key, payload)
    }

    fun removeApi(key: String) {
        val file = apiFileFor(key)
        if (file.isFile) {
            val size = file.length()
            if (file.delete()) {
                adjustTrackedBytes(-size)
                _statsFlow.value = _statsFlow.value.let { cur ->
                    cur.copy(
                        apiBytes = (cur.apiBytes - size).coerceAtLeast(0L),
                        apiEntryCount = (cur.apiEntryCount - 1).coerceAtLeast(0),
                        maxBytes = maxBytes,
                    )
                }
            }
        }
    }

    fun getImageBytes(key: String): ByteArray? {
        val file = imageFileFor(key)
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            val bytes = file.readBytes()
            if (bytes.isEmpty()) {
                val removed = file.length()
                if (file.delete()) adjustTrackedBytes(-removed)
                null
            } else {
                touchThrottled(file)
                bytes
            }
        }.getOrNull()
    }

    fun putImageBytes(key: String, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val file = imageFileFor(key)
        writeAtomically(file, bytes, imageDir)
    }

    fun removeImage(key: String) {
        val file = imageFileFor(key)
        if (file.isFile) {
            val size = file.length()
            if (file.delete()) {
                adjustTrackedBytes(-size)
                _statsFlow.value = _statsFlow.value.let { cur ->
                    cur.copy(
                        imageBytes = (cur.imageBytes - size).coerceAtLeast(0L),
                        imageEntryCount = (cur.imageEntryCount - 1).coerceAtLeast(0),
                        maxBytes = maxBytes,
                    )
                }
            }
        }
    }

    fun clearApiCache(): CacheStats = synchronized(evictLock) {
        apiDir.listFiles()?.forEach { runCatching { it.delete() } }
        refreshStatsLocked()
    }

    fun clearImageCache(): CacheStats = synchronized(evictLock) {
        imageDir.listFiles()?.forEach { runCatching { it.delete() } }
        refreshStatsLocked()
    }

    fun clearAll(): CacheStats = synchronized(evictLock) {
        apiDir.listFiles()?.forEach { runCatching { it.delete() } }
        imageDir.listFiles()?.forEach { runCatching { it.delete() } }
        refreshStatsLocked()
    }

    fun refreshStats(): CacheStats = synchronized(evictLock) {
        refreshStatsLocked()
    }

    private fun apiFileFor(key: String): File = File(apiDir, "${JmCrypto.md5Hex(key)}.json")

    private fun imageFileFor(key: String): File = File(imageDir, JmCrypto.md5Hex(key))

    private fun touchThrottled(file: File) {
        val now = System.currentTimeMillis()
        if (now - file.lastModified() > TOUCH_THROTTLE_MS) {
            runCatching { file.setLastModified(now) }
        }
    }

    private fun writeAtomically(target: File, bytes: ByteArray, parentDir: File) {
        if (!parentDir.exists()) parentDir.mkdirs()
        val tmp = File(parentDir, ".tmp_${target.name}_${System.nanoTime()}")
        val oldSize = if (target.isFile) target.length() else 0L
        val wrote = try {
            tmp.writeBytes(bytes)
            moveReplace(tmp, target)
            true
        } catch (_: Exception) {
            runCatching { tmp.delete() }
            false
        }
        if (!wrote) return

        val delta = bytes.size.toLong() - oldSize
        val currentTotal = trackedTotalBytes.get()
        if (currentTotal < 0L) {
            synchronized(evictLock) {
                evictIfNeededLocked(forceStrict = false)
            }
        } else {
            val nextTotal = trackedTotalBytes.addAndGet(delta).coerceAtLeast(0L)
            val curStats = _statsFlow.value
            val isApi = parentDir == apiDir
            val nextApiBytes = if (isApi) (curStats.apiBytes + delta).coerceAtLeast(0L) else curStats.apiBytes
            val nextImgBytes = if (!isApi) (curStats.imageBytes + delta).coerceAtLeast(0L) else curStats.imageBytes
            val nextApiCount = if (isApi && oldSize == 0L) curStats.apiEntryCount + 1 else curStats.apiEntryCount
            val nextImgCount = if (!isApi && oldSize == 0L) curStats.imageEntryCount + 1 else curStats.imageEntryCount
            _statsFlow.value = CacheStats(
                apiBytes = nextApiBytes,
                imageBytes = nextImgBytes,
                apiEntryCount = nextApiCount,
                imageEntryCount = nextImgCount,
                maxBytes = maxBytes,
            )
            if (nextTotal > maxBytes) {
                synchronized(evictLock) {
                    evictIfNeededLocked(forceStrict = false)
                }
            }
        }
    }

    private fun moveReplace(src: File, dst: File) {
        try {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            try {
                Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                if (dst.exists()) dst.delete()
                if (!src.renameTo(dst)) {
                    throw IllegalStateException("无法替换缓存文件: ${dst.absolutePath}")
                }
            }
        }
    }

    private fun adjustTrackedBytes(delta: Long) {
        val current = trackedTotalBytes.get()
        if (current >= 0L) {
            trackedTotalBytes.set((current + delta).coerceAtLeast(0L))
        }
    }

    private fun evictIfNeededLocked(forceStrict: Boolean) {
        val now = System.currentTimeMillis()
        val entries = mutableListOf<CacheEntry>()
        var apiBytes = 0L
        var imageBytes = 0L
        var apiCount = 0
        var imageCount = 0

        fun scan(dir: File, isApi: Boolean) {
            val files = dir.listFiles() ?: return
            for (f in files) {
                if (!f.isFile) continue
                if (f.name.startsWith(".tmp_")) {
                    if (now - f.lastModified() > ORPHAN_TMP_AGE_MS) {
                        runCatching { f.delete() }
                    }
                    continue
                }
                val len = f.length()
                val lm = f.lastModified()
                entries.add(CacheEntry(file = f, size = len, lastModified = lm, isApi = isApi))
                if (isApi) {
                    apiBytes += len
                    apiCount++
                } else {
                    imageBytes += len
                    imageCount++
                }
            }
        }

        scan(apiDir, isApi = true)
        scan(imageDir, isApi = false)

        var total = apiBytes + imageBytes
        if (total > maxBytes) {
            val target = if (forceStrict) maxBytes else (maxBytes * 9L) / 10L
            entries.sortBy { it.lastModified }
            for (e in entries) {
                if (total <= target) break
                if (runCatching { e.file.delete() }.getOrDefault(false)) {
                    total -= e.size
                    if (e.isApi) {
                        apiBytes = (apiBytes - e.size).coerceAtLeast(0L)
                        apiCount = (apiCount - 1).coerceAtLeast(0)
                    } else {
                        imageBytes = (imageBytes - e.size).coerceAtLeast(0L)
                        imageCount = (imageCount - 1).coerceAtLeast(0)
                    }
                }
            }
        }

        val finalTotal = (apiBytes + imageBytes).coerceAtLeast(0L)
        trackedTotalBytes.set(finalTotal)
        _statsFlow.value = CacheStats(
            apiBytes = apiBytes,
            imageBytes = imageBytes,
            apiEntryCount = apiCount,
            imageEntryCount = imageCount,
            maxBytes = maxBytes,
        )
    }

    private fun refreshStatsLocked(): CacheStats {
        val now = System.currentTimeMillis()
        var apiBytes = 0L
        var imageBytes = 0L
        var apiCount = 0
        var imageCount = 0

        fun scan(dir: File, isApi: Boolean) {
            val files = dir.listFiles() ?: return
            for (f in files) {
                if (!f.isFile) continue
                if (f.name.startsWith(".tmp_")) {
                    if (now - f.lastModified() > ORPHAN_TMP_AGE_MS) {
                        runCatching { f.delete() }
                    }
                    continue
                }
                val len = f.length()
                if (isApi) {
                    apiBytes += len
                    apiCount++
                } else {
                    imageBytes += len
                    imageCount++
                }
            }
        }

        scan(apiDir, isApi = true)
        scan(imageDir, isApi = false)

        trackedTotalBytes.set(apiBytes + imageBytes)
        val stats = CacheStats(
            apiBytes = apiBytes,
            imageBytes = imageBytes,
            apiEntryCount = apiCount,
            imageEntryCount = imageCount,
            maxBytes = maxBytes,
        )
        _statsFlow.value = stats
        return stats
    }

    private data class CacheEntry(
        val file: File,
        val size: Long,
        val lastModified: Long,
        val isApi: Boolean,
    )

    companion object {
        const val DEFAULT_MAX_BYTES: Long = 1024L * 1024L * 1024L // 1 GB
        private const val MIN_MAX_BYTES: Long = 1024L
        private const val TOUCH_THROTTLE_MS: Long = 60_000L
        private const val ORPHAN_TMP_AGE_MS: Long = 5L * 60_000L
    }
}
