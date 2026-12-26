package com.jmcomic.kmp.ui

import androidx.compose.runtime.staticCompositionLocalOf
import com.jmcomic.kmp.core.download.DownloadEngine
import com.jmcomic.kmp.core.model.AppSettings
import com.jmcomic.kmp.core.model.ReadingProgress
import com.jmcomic.kmp.core.network.JmApiClient
import com.jmcomic.kmp.core.storage.JmDatabase
import com.jmcomic.kmp.core.storage.JmDiskCache
import com.jmcomic.kmp.core.storage.PlatformPaths
import com.jmcomic.kmp.core.storage.createJmDatabase
import com.jmcomic.kmp.ui.imageloader.JmImageLoader
import com.jmcomic.kmp.ui.state.DiscoverStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AppContainer {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: JmDatabase = createJmDatabase(PlatformPaths.databasePath())

    private val initialSettings: AppSettings = (database.loadSettings() ?: AppSettings()).let { loaded ->
        val effectiveRoot = PlatformPaths.resolveEffectiveDownloadRoot(loaded.downloadRootPath)
        if (effectiveRoot != loaded.downloadRootPath) {
            loaded.copy(downloadRootPath = effectiveRoot).also { database.saveSettings(it) }
        } else {
            loaded
        }
    }

    private val settingsLock = Any()

    private val _settings = MutableStateFlow(initialSettings)
    val settingsFlow: StateFlow<AppSettings> = _settings.asStateFlow()

    val apiClient: JmApiClient = JmApiClient(
        initialSettings = initialSettings,
        onSessionUpdated = { cookies, userId, jwt, profile ->
            updateSettings {
                it.copy(
                    savedCookies = cookies,
                    savedUserId = userId,
                    savedJwtToken = jwt,
                    savedUserProfile = profile ?: it.savedUserProfile.takeIf { cookies.isNotEmpty() },
                )
            }
        },
    )

    val downloadEngine: DownloadEngine = DownloadEngine(
        apiClient = apiClient,
        database = database,
        settingsProvider = { _settings.value },
    )

    val diskCache: JmDiskCache = JmDiskCache(
        cacheRootDir = PlatformPaths.cacheDir(),
        initialMaxBytes = initialSettings.maxCacheSizeMb.toLong().coerceAtLeast(64L) * 1024L * 1024L,
    )

    val imageLoader: JmImageLoader = JmImageLoader(
        apiClient = apiClient,
        diskCache = diskCache,
    )

    val discoverState: DiscoverStateHolder = DiscoverStateHolder(
        apiClient = apiClient,
        diskCache = diskCache,
    )

    private val _readingProgressMap = MutableStateFlow(
        database.getAllReadingProgress().associateBy { it.albumId }
    )
    val readingProgressFlow: StateFlow<Map<String, ReadingProgress>> = _readingProgressMap.asStateFlow()

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val prev: AppSettings
        val next: AppSettings
        synchronized(settingsLock) {
            prev = _settings.value
            next = transform(prev)
            _settings.value = next
            database.saveSettings(next)
            apiClient.updateSettings(next)
        }
        if (next.maxCacheSizeMb != prev.maxCacheSizeMb) {
            val bytes = next.maxCacheSizeMb.toLong().coerceAtLeast(64L) * 1024L * 1024L
            ioScope.launch { diskCache.setMaxSizeBytes(bytes) }
        }
    }

    fun refreshCacheStats() {
        ioScope.launch { diskCache.refreshStats() }
    }

    fun clearApiCache(onDone: () -> Unit = {}) {
        ioScope.launch {
            diskCache.clearApiCache()
            onDone()
        }
    }

    fun clearAllCache(onDone: () -> Unit = {}) {
        ioScope.launch {
            imageLoader.clearMemoryCache()
            diskCache.clearAll()
            onDone()
        }
    }

    fun saveReadingProgress(progress: ReadingProgress) {
        database.upsertReadingProgress(progress)
        _readingProgressMap.value = _readingProgressMap.value + (progress.albumId to progress)
    }

    fun getReadingProgress(albumId: String): ReadingProgress? = _readingProgressMap.value[albumId]

    fun shutdown() {
        discoverState.shutdown()
        downloadEngine.shutdown()
        imageLoader.shutdown()
        ioScope.cancel()
        database.close()
    }
}

val LocalAppContainer = staticCompositionLocalOf<AppContainer> {
    error("LocalAppContainer 尚未提供")
}
