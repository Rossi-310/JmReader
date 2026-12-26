package com.jmcomic.kmp.core.model

import kotlinx.serialization.Serializable

@Serializable
data class AlbumSummary(
    val id: String,
    val name: String,
    val author: String = "",
    val description: String = "",
    val tags: List<String> = emptyList(),
    val categoryTitle: String = "",
    val imageUrl: String = "",
)

@Serializable
data class ChapterSummary(
    val id: String,
    val index: Int,
    val name: String,
) {
    val displayTitle: String
        get() = if (name.isBlank()) "第${index}話" else if (name.contains("第") && (name.contains("話") || name.contains("话"))) name else "第${index}話 $name"
}

@Serializable
data class AlbumDetail(
    val id: String,
    val seriesId: String = "0",
    val name: String,
    val description: String = "",
    val authors: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val works: List<String> = emptyList(),
    val actors: List<String> = emptyList(),
    val pageCount: Int = 0,
    val pubDate: String = "",
    val views: String = "0",
    val likes: String = "0",
    val commentCount: Int = 0,
    val isFavorite: Boolean = false,
    val isLiked: Boolean = false,
    val chapters: List<ChapterSummary> = emptyList(),
    val relatedAlbums: List<AlbumSummary> = emptyList(),
) {
    val primaryAuthor: String
        get() = authors.firstOrNull()?.takeIf { it.isNotBlank() } ?: JmConstants.DEFAULT_AUTHOR

    val isSingleChapter: Boolean
        get() = chapters.size <= 1
}

@Serializable
data class PageImageRef(
    val index: Int,
    val fileName: String,
) {
    val nameWithoutExt: String
        get() {
            val dot = fileName.lastIndexOf('.')
            return if (dot > 0) fileName.substring(0, dot) else fileName
        }

    val suffix: String
        get() {
            val dot = fileName.lastIndexOf('.')
            return if (dot >= 0) fileName.substring(dot).lowercase() else ".webp"
        }

    val isGif: Boolean
        get() = suffix == ".gif"
}

@Serializable
data class ChapterDetail(
    val id: String,
    val albumId: String,
    val name: String,
    val sort: Int,
    val scrambleId: Int,
    val tags: List<String> = emptyList(),
    val images: List<PageImageRef> = emptyList(),
)

@Serializable
data class CommentItem(
    val cid: String,
    val albumId: String = "",
    val userId: String = "",
    val username: String = "",
    val nickname: String = "",
    val content: String = "",
    val addTime: String = "",
    val likes: String = "0",
    val isSpoiler: Boolean = false,
    val replies: List<CommentItem> = emptyList(),
)

@Serializable
data class FavoriteFolder(
    val fid: String,
    val name: String,
    val uid: String = "",
)

@Serializable
data class FavoritePageResult(
    val items: List<AlbumSummary>,
    val folders: List<FavoriteFolder>,
    val total: Int,
    val page: Int,
    val pageSize: Int = JmConstants.PAGE_SIZE_FAVORITE,
) {
    val hasMore: Boolean
        get() = page * pageSize < total && items.isNotEmpty()
}

@Serializable
data class PagedResult<T>(
    val items: List<T>,
    val total: Int,
    val page: Int,
    val pageSize: Int,
) {
    val hasMore: Boolean
        get() = if (total > 0) page * pageSize < total && items.isNotEmpty() else items.size >= pageSize
}

@Serializable
data class WeekCategory(
    val id: String,
    val title: String,
    val time: String,
)

@Serializable
data class WeekTypeItem(
    val id: String,
    val title: String,
)

@Serializable
data class WeekMetadata(
    val categories: List<WeekCategory> = emptyList(),
    val types: List<WeekTypeItem> = emptyList(),
)

@Serializable
data class UserProfile(
    val uid: String = "",
    val username: String = "",
    val email: String = "",
    val level: Int = 0,
    val levelName: String = "",
    val exp: String = "0",
    val expPercent: Int = 0,
    val coin: Int = 0,
    val favoritesCount: Int = 0,
    val favoritesMax: Int = 0,
    val avatarUrl: String = "",
)

@Serializable
data class DailyInfo(
    val dailyId: String = "",
    val signedDays: Int = 0,
    val rawMessage: String = "",
)

@Serializable
data class DailyCheckinResult(
    val success: Boolean,
    val alreadyCheckedIn: Boolean,
    val message: String,
)

@Serializable
data class ProxyConfig(
    val mode: ProxyMode = ProxyMode.NONE,
    val host: String = "127.0.0.1",
    val port: Int = 7890,
)

@Serializable
data class DomainPingResult(
    val domain: String,
    val latencyMs: Long?,
    val ok: Boolean,
    val error: String? = null,
)

@Serializable
data class AppSettings(
    val downloadRootPath: String = "",
    val chapterConcurrency: Int = 2,
    val imageConcurrency: Int = 6,
    val exportComicInfoXml: Boolean = true,
    val exportMetaJson: Boolean = true,
    val exportCbzArchive: Boolean = false,
    val autoUpdateApiDomains: Boolean = true,
    val customApiDomains: List<String> = emptyList(),
    val customImageDomains: List<String> = emptyList(),
    val proxy: ProxyConfig = ProxyConfig(),
    val defaultReaderMode: ReaderMode = ReaderMode.VERTICAL,
    val darkTheme: Boolean = true,
    val savedUsername: String = "",
    val savedPassword: String = "",
    val savedCookies: Map<String, String> = emptyMap(),
    val savedUserId: String = "",
    val savedJwtToken: String = "",
    val savedUserProfile: UserProfile? = null,
    val minimizeToTrayOnClose: Boolean = true,
    val maxCacheSizeMb: Int = 1024,
)

@Serializable
enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
}

@Serializable
data class DownloadChapterTask(
    val chapterId: String,
    val albumId: String,
    val index: Int,
    val title: String,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val totalPages: Int = 0,
    val downloadedPages: Int = 0,
    val outputDir: String = "",
    val errorMessage: String = "",
)

@Serializable
data class DownloadAlbumTask(
    val albumId: String,
    val title: String,
    val author: String = "",
    val tags: List<String> = emptyList(),
    val description: String = "",
    val totalChapters: Int = 0,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val totalPages: Int = 0,
    val downloadedPages: Int = 0,
    val outputDir: String = "",
    val coverPath: String = "",
    val errorMessage: String = "",
    val updatedAt: Long = 0L,
    val chapters: List<DownloadChapterTask> = emptyList(),
)

@Serializable
data class LocalChapterEntry(
    val chapterId: String,
    val index: Int,
    val title: String,
    val dirPath: String,
    val pageFiles: List<String> = emptyList(),
)

@Serializable
data class LocalAlbumEntry(
    val albumId: String,
    val title: String,
    val author: String = "",
    val description: String = "",
    val tags: List<String> = emptyList(),
    val coverPath: String = "",
    val rootDir: String,
    val pageCount: Int = 0,
    val downloadedAt: Long = 0L,
    val chapters: List<LocalChapterEntry> = emptyList(),
)

@Serializable
data class ReadingProgress(
    val albumId: String,
    val chapterId: String,
    val chapterIndex: Int,
    val chapterTitle: String = "",
    val pageIndex: Int,
    val totalPages: Int = 0,
    val updatedAt: Long = 0L,
)

@Serializable
data class CacheEnvelope(
    val key: String,
    val updatedAt: Long,
    val payloadJson: String,
)

@Serializable
data class CachedAlbumPage(
    val items: List<AlbumSummary> = emptyList(),
    val hasMore: Boolean = false,
    val currentPage: Int = 1,
)

data class CacheStats(
    val apiBytes: Long = 0L,
    val imageBytes: Long = 0L,
    val apiEntryCount: Int = 0,
    val imageEntryCount: Int = 0,
    val maxBytes: Long = 1024L * 1024L * 1024L,
) {
    val totalBytes: Long get() = apiBytes + imageBytes
}
