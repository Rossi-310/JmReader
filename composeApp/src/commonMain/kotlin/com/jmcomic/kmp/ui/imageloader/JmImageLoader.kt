package com.jmcomic.kmp.ui.imageloader

import com.jmcomic.kmp.core.imaging.JmScrambleTool
import com.jmcomic.kmp.core.imaging.PlatformImageCodec
import com.jmcomic.kmp.core.model.PageImageRef
import com.jmcomic.kmp.core.network.JmApiClient
import com.jmcomic.kmp.core.storage.JmDiskCache
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap

sealed class JmImageRequest {
    abstract val cacheKey: String

    data class Cover(val albumId: String, val thumb: Boolean = true) : JmImageRequest() {
        override val cacheKey: String = "cover_${albumId}_${if (thumb) "3x4" else "full"}"
    }

    data class ChapterPage(
        val photoId: String,
        val scrambleId: Int,
        val page: PageImageRef,
    ) : JmImageRequest() {
        override val cacheKey: String = "page_${photoId}_${scrambleId}_${page.fileName}"
    }

    data class LocalFile(val path: String) : JmImageRequest() {
        override val cacheKey: String = "file_$path"
    }
}

class JmImageLoader(
    private val apiClient: JmApiClient,
    private val diskCache: JmDiskCache,
    private val maxMemoryBytes: Long = 96L * 1024L * 1024L,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val networkSemaphore = Semaphore(6)
    private val inFlight = ConcurrentHashMap<String, Deferred<DecodedMedia?>>()
    private val memoryCacheLock = Any()
    private var currentMemoryBytes: Long = 0L
    private val memoryCache = object : LinkedHashMap<String, Pair<DecodedMedia, Long>>(64, 0.75f, true) {}

    fun getCachedFromMemory(key: String): DecodedMedia? = synchronized(memoryCacheLock) {
        memoryCache[key]?.first
    }

    suspend fun load(request: JmImageRequest): DecodedMedia? {
        getCachedFromMemory(request.cacheKey)?.let { return it }

        val deferred = inFlight.computeIfAbsent(request.cacheKey) {
            scope.async {
                try {
                    loadInternal(request)
                } finally {
                    inFlight.remove(request.cacheKey)
                }
            }
        }
        return deferred.await()
    }

    fun prefetch(requests: List<JmImageRequest>) {
        requests.forEach { req ->
            if (getCachedFromMemory(req.cacheKey) != null || inFlight.containsKey(req.cacheKey)) return@forEach
            scope.launch {
                runCatching { load(req) }
            }
        }
    }

    fun invalidate(request: JmImageRequest) {
        synchronized(memoryCacheLock) {
            memoryCache.remove(request.cacheKey)?.let { currentMemoryBytes -= it.second }
        }
        inFlight.remove(request.cacheKey)?.cancel()
        diskCache.removeImage(request.cacheKey)
    }

    suspend fun reload(request: JmImageRequest): DecodedMedia? {
        invalidate(request)
        return load(request)
    }

    fun clearMemoryCache() {
        synchronized(memoryCacheLock) {
            memoryCache.clear()
            currentMemoryBytes = 0L
        }
    }

    fun clearCache() {
        clearMemoryCache()
        diskCache.clearImageCache()
    }

    private suspend fun loadInternal(request: JmImageRequest): DecodedMedia? = withContext(Dispatchers.IO) {
        val bytes = when (request) {
            is JmImageRequest.LocalFile -> {
                val f = File(request.path)
                if (f.isFile && f.length() > 0L) runCatching { f.readBytes() }.getOrNull() else null
            }
            is JmImageRequest.Cover -> loadWithDiskCache(request.cacheKey) {
                apiClient.fetchCoverBytes(request.albumId, request.thumb)
            }
            is JmImageRequest.ChapterPage -> loadWithDiskCache(request.cacheKey) {
                val raw = apiClient.fetchChapterPageBytes(request.photoId, request.page.fileName)
                val pidInt = request.photoId.toIntOrNull() ?: 0
                val num = JmScrambleTool.getScrambleNum(
                    scrambleId = request.scrambleId,
                    photoId = pidInt,
                    fileNameWithoutExt = request.page.nameWithoutExt,
                    suffix = request.page.suffix,
                )
                if (num > 1) {
                    PlatformImageCodec.descrambleImageBytes(raw, num, targetExtension = null, quality = 92)
                } else {
                    raw
                }
            }
        } ?: return@withContext null

        val media = decodeMedia(bytes) ?: run {
            if (request !is JmImageRequest.LocalFile) {
                diskCache.removeImage(request.cacheKey)
            }
            return@withContext null
        }
        putInMemory(request.cacheKey, media)
        media
    }

    private suspend fun loadWithDiskCache(key: String, fetcher: suspend () -> ByteArray): ByteArray? {
        diskCache.getImageBytes(key)?.takeIf { it.isNotEmpty() }?.let { return it }
        val fetched = networkSemaphore.withPermit {
            runCatching { fetcher() }.getOrNull()
        } ?: return null
        diskCache.putImageBytes(key, fetched)
        return fetched
    }

    private fun putInMemory(key: String, media: DecodedMedia) {
        val estimatedBytes = media.estimatedMemoryBytes
        if (estimatedBytes <= 0L || estimatedBytes > (maxMemoryBytes * 2L) / 3L) return
        synchronized(memoryCacheLock) {
            memoryCache.remove(key)?.let { currentMemoryBytes -= it.second }
            memoryCache[key] = media to estimatedBytes
            currentMemoryBytes += estimatedBytes
            val iter = memoryCache.entries.iterator()
            while (currentMemoryBytes > maxMemoryBytes && iter.hasNext()) {
                val entry = iter.next()
                currentMemoryBytes -= entry.value.second
                iter.remove()
            }
        }
    }

    fun shutdown() {
        scope.cancel()
    }
}
