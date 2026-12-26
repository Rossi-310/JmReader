package com.jmcomic.kmp.core.download

import com.jmcomic.kmp.core.export.MetadataAndArchiveExporter
import com.jmcomic.kmp.core.imaging.JmScrambleTool
import com.jmcomic.kmp.core.imaging.PlatformImageCodec
import com.jmcomic.kmp.core.model.*
import com.jmcomic.kmp.core.network.JmApiClient
import com.jmcomic.kmp.core.storage.JmDatabase
import com.jmcomic.kmp.core.storage.PlatformPaths
import com.jmcomic.kmp.core.util.JmTextParser
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class DownloadEngine(
    private val apiClient: JmApiClient,
    private val database: JmDatabase,
    private val settingsProvider: () -> AppSettings,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _tasks = MutableStateFlow<List<DownloadAlbumTask>>(emptyList())
    val tasksFlow: StateFlow<List<DownloadAlbumTask>> = _tasks.asStateFlow()

    private val _activeCount = MutableStateFlow(0)
    val activeCountFlow: StateFlow<Int> = _activeCount.asStateFlow()

    private val _localLibrary = MutableStateFlow<List<LocalAlbumEntry>>(emptyList())
    val localLibraryFlow: StateFlow<List<LocalAlbumEntry>> = _localLibrary.asStateFlow()

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val stateLock = Any()

    init {
        val restored = database.getAllDownloadTasks().map { task ->
            if (task.status == DownloadStatus.DOWNLOADING) {
                task.copy(
                    status = DownloadStatus.PAUSED,
                    chapters = task.chapters.map { ch ->
                        if (ch.status == DownloadStatus.DOWNLOADING) {
                            ch.copy(status = DownloadStatus.PAUSED)
                        } else ch
                    },
                )
            } else task
        }
        _tasks.value = restored
        _localLibrary.value = database.getAllLocalAlbums()
        recomputeActiveCount()
    }

    fun enqueueAlbum(album: AlbumDetail, selectedChapterIds: Set<String>? = null) {
        val chaptersToDownload = if (selectedChapterIds.isNullOrEmpty()) {
            album.chapters
        } else {
            album.chapters.filter { it.id in selectedChapterIds }.ifEmpty { album.chapters }
        }

        val now = System.currentTimeMillis()
        val settings = settingsProvider()
        val downloadRoot = resolveDownloadRoot(settings)
        val albumRootDir = File(downloadRoot, JmTextParser.formatAlbumRootDirName(album.id, album.name))

        val existing = _tasks.value.firstOrNull { it.albumId == album.id }
        val chapterTasks = chaptersToDownload.map { ch ->
            val prev = existing?.chapters?.firstOrNull { it.chapterId == ch.id }
            val chDir = if (album.isSingleChapter && chaptersToDownload.size == 1) {
                albumRootDir
            } else {
                File(albumRootDir, JmTextParser.formatChapterDirName(ch.index, ch.name))
            }
            DownloadChapterTask(
                chapterId = ch.id,
                albumId = album.id,
                index = ch.index,
                title = ch.name,
                status = if (prev?.status == DownloadStatus.COMPLETED && File(prev.outputDir).exists()) {
                    DownloadStatus.COMPLETED
                } else DownloadStatus.QUEUED,
                totalPages = prev?.totalPages ?: 0,
                downloadedPages = prev?.downloadedPages ?: 0,
                outputDir = chDir.absolutePath,
            )
        }

        val task = DownloadAlbumTask(
            albumId = album.id,
            title = album.name,
            author = album.primaryAuthor,
            tags = album.tags,
            description = album.description,
            totalChapters = chapterTasks.size,
            status = DownloadStatus.QUEUED,
            totalPages = chapterTasks.sumOf { it.totalPages }.takeIf { it > 0 } ?: album.pageCount,
            downloadedPages = chapterTasks.sumOf { it.downloadedPages },
            outputDir = albumRootDir.absolutePath,
            coverPath = existing?.coverPath.orEmpty(),
            errorMessage = "",
            updatedAt = now,
            chapters = chapterTasks,
        )

        upsertTask(task)
        startTaskJob(album.id, album)
    }

    fun pauseTask(albumId: String) {
        activeJobs.remove(albumId)?.cancel()
        updateTask(albumId) { task ->
            task.copy(
                status = DownloadStatus.PAUSED,
                updatedAt = System.currentTimeMillis(),
                chapters = task.chapters.map { ch ->
                    if (ch.status == DownloadStatus.DOWNLOADING || ch.status == DownloadStatus.QUEUED) {
                        ch.copy(status = DownloadStatus.PAUSED)
                    } else ch
                },
            )
        }
        recomputeActiveCount()
    }

    fun resumeTask(albumId: String) {
        val task = _tasks.value.firstOrNull { it.albumId == albumId } ?: return
        if (task.status == DownloadStatus.COMPLETED) return
        updateTask(albumId) { t ->
            t.copy(
                status = DownloadStatus.QUEUED,
                errorMessage = "",
                updatedAt = System.currentTimeMillis(),
                chapters = t.chapters.map { ch ->
                    if (ch.status != DownloadStatus.COMPLETED) {
                        ch.copy(status = DownloadStatus.QUEUED, errorMessage = "")
                    } else ch
                },
            )
        }
        startTaskJob(albumId, cachedAlbum = null)
    }

    fun retryFailed(albumId: String) = resumeTask(albumId)

    fun pauseAll() {
        val ids = activeJobs.keys.toList()
        ids.forEach { pauseTask(it) }
    }

    fun resumeAll() {
        _tasks.value
            .filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }
            .forEach { resumeTask(it.albumId) }
    }

    fun cancelAndDeleteTask(albumId: String, deleteFiles: Boolean) {
        activeJobs.remove(albumId)?.cancel()
        val task = _tasks.value.firstOrNull { it.albumId == albumId }
        if (deleteFiles && task != null && task.outputDir.isNotBlank()) {
            runCatching { File(task.outputDir).deleteRecursively() }
        }
        synchronized(stateLock) {
            _tasks.update { list -> list.filterNot { it.albumId == albumId } }
            database.deleteDownloadTask(albumId)
            if (deleteFiles) {
                database.deleteLocalAlbum(albumId)
                _localLibrary.value = database.getAllLocalAlbums()
            }
        }
        recomputeActiveCount()
    }

    fun deleteLocalAlbum(albumId: String, deleteFiles: Boolean) {
        val entry = database.getLocalAlbum(albumId)
        if (deleteFiles && entry != null) {
            runCatching { File(entry.rootDir).deleteRecursively() }
        }
        database.deleteLocalAlbum(albumId)
        _localLibrary.value = database.getAllLocalAlbums()
    }

    fun refreshLocalLibrary() {
        _localLibrary.value = database.getAllLocalAlbums()
    }

    fun shutdown() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        scope.cancel()
    }

    private fun startTaskJob(albumId: String, cachedAlbum: AlbumDetail?) {
        if (activeJobs[albumId]?.isActive == true) return
        val job = scope.launch {
            try {
                executeAlbumDownload(albumId, cachedAlbum)
            } catch (_: CancellationException) {
                // 正常暂停/取消
            } catch (e: Exception) {
                updateTask(albumId) { task ->
                    task.copy(
                        status = DownloadStatus.FAILED,
                        errorMessage = e.message ?: "下载失败",
                        updatedAt = System.currentTimeMillis(),
                    )
                }
            } finally {
                activeJobs.remove(albumId)
                recomputeActiveCount()
            }
        }
        activeJobs[albumId] = job
        recomputeActiveCount()
    }

    private suspend fun executeAlbumDownload(albumId: String, cachedAlbum: AlbumDetail?) = coroutineScope {
        val settings = settingsProvider()
        val album = cachedAlbum ?: apiClient.getAlbumDetail(albumId)
        val initialTask = _tasks.value.firstOrNull { it.albumId == albumId } ?: return@coroutineScope

        val albumRootDir = File(initialTask.outputDir)
        if (!albumRootDir.exists()) albumRootDir.mkdirs()
        PlatformPaths.ensureHiddenFromMediaScan(albumRootDir)

        val relativeAlbumSubDir = albumRootDir.name

        updateTask(albumId) {
            it.copy(
                status = DownloadStatus.DOWNLOADING,
                errorMessage = "",
                updatedAt = System.currentTimeMillis(),
            )
        }

        // 1. 拉取封面保存为 cover.jpg（便于离线书架秒开）
        val coverFile = File(albumRootDir, "cover.jpg")
        if (!coverFile.exists() || coverFile.length() == 0L) {
            runCatching {
                val bytes = apiClient.fetchCoverBytes(album.id, thumb = false)
                writeFileAtomically(coverFile, bytes)
            }
        }
        if (coverFile.isFile) {
            updateTask(albumId) { it.copy(coverPath = coverFile.absolutePath) }
        }

        val chapterSemaphore = Semaphore(settings.chapterConcurrency.coerceIn(1, 5))
        val imageSemaphore = Semaphore(settings.imageConcurrency.coerceIn(1, 16))

        val isSingleChapterDownload = album.isSingleChapter && initialTask.chapters.size == 1

        val chapterResults = initialTask.chapters.map { chTask ->
            async {
                chapterSemaphore.withPermit {
                    downloadSingleChapter(
                        album = album,
                        chapterTask = chTask,
                        albumRootDir = albumRootDir,
                        isSingleChapterAlbum = isSingleChapterDownload,
                        settings = settings,
                        imageSemaphore = imageSemaphore,
                        relativeAlbumSubDir = relativeAlbumSubDir,
                    )
                }
            }
        }.awaitAll()

        // 2. 多章节时在根目录补充整本元数据
        val allSortedImages = chapterResults.flatMap { it.imageFiles }

        if (!isSingleChapterDownload) {
            if (settings.exportComicInfoXml) {
                runCatching {
                    MetadataAndArchiveExporter.writeComicInfoXml(
                        targetDir = albumRootDir,
                        album = album,
                        chapter = null,
                        pageCount = allSortedImages.size,
                    )
                }
            }
            if (settings.exportMetaJson) {
                runCatching {
                    MetadataAndArchiveExporter.writeMetaJson(
                        targetDir = albumRootDir,
                        album = album,
                        chapter = null,
                        pageCount = allSortedImages.size,
                    )
                }
            }
        }

        // 3. 写入本地书架 SQLite 索引
        val localChapters = chapterResults.map { res ->
            LocalChapterEntry(
                chapterId = res.chapterTask.chapterId,
                index = res.chapterTask.index,
                title = res.chapterTask.title,
                dirPath = res.chapterDir.absolutePath,
                pageFiles = res.imageFiles.map { it.absolutePath },
            )
        }.sortedBy { it.index }

        val localEntry = LocalAlbumEntry(
            albumId = album.id,
            title = album.name,
            author = album.primaryAuthor,
            description = album.description,
            tags = album.tags,
            coverPath = coverFile.takeIf { it.isFile }?.absolutePath.orEmpty(),
            rootDir = albumRootDir.absolutePath,
            pageCount = allSortedImages.size,
            downloadedAt = System.currentTimeMillis(),
            chapters = localChapters,
        )
        database.upsertLocalAlbum(localEntry)
        _localLibrary.value = database.getAllLocalAlbums()

        updateTask(albumId) { task ->
            val totalDownloaded = task.chapters.sumOf { it.downloadedPages }
            val totalPages = task.chapters.sumOf { it.totalPages }.coerceAtLeast(totalDownloaded)
            task.copy(
                status = DownloadStatus.COMPLETED,
                totalPages = totalPages,
                downloadedPages = totalDownloaded,
                errorMessage = "",
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    private data class ChapterDownloadResult(
        val chapterTask: DownloadChapterTask,
        val chapterDir: File,
        val imageFiles: List<File>,
    )

    private suspend fun downloadSingleChapter(
        album: AlbumDetail,
        chapterTask: DownloadChapterTask,
        albumRootDir: File,
        isSingleChapterAlbum: Boolean,
        settings: AppSettings,
        imageSemaphore: Semaphore,
        relativeAlbumSubDir: String,
    ): ChapterDownloadResult = coroutineScope {
        val chapterDir = File(chapterTask.outputDir)
        if (!chapterDir.exists()) chapterDir.mkdirs()
        PlatformPaths.ensureHiddenFromMediaScan(chapterDir)

        val relSubDir = if (isSingleChapterAlbum) {
            relativeAlbumSubDir
        } else {
            "$relativeAlbumSubDir/${chapterDir.name}"
        }

        val detail = apiClient.getChapterDetail(chapterTask.chapterId)
        val total = detail.images.size
        updateChapter(album.id, chapterTask.chapterId) {
            it.copy(status = DownloadStatus.DOWNLOADING, totalPages = total, errorMessage = "")
        }

        val photoIdInt = detail.id.toIntOrNull() ?: 0
        val completedCount = java.util.concurrent.atomic.AtomicInteger(0)

        val downloadedFiles = detail.images.map { pageRef ->
            async {
                imageSemaphore.withPermit {
                    ensureActive()
                    val targetName = String.format("%05d%s", pageRef.index, pageRef.suffix)
                    val targetFile = File(chapterDir, targetName)
                    if (!targetFile.isFile || targetFile.length() == 0L) {
                        val rawBytes = apiClient.fetchChapterPageBytes(detail.id, pageRef.fileName)
                        val sliceNum = JmScrambleTool.getScrambleNum(
                            scrambleId = detail.scrambleId,
                            photoId = photoIdInt,
                            fileNameWithoutExt = pageRef.nameWithoutExt,
                            suffix = pageRef.suffix,
                        )
                        val decodedBytes = if (sliceNum > 1) {
                            PlatformImageCodec.descrambleImageBytes(
                                encoded = rawBytes,
                                sliceNum = sliceNum,
                                targetExtension = pageRef.suffix,
                                quality = 92,
                            )
                        } else {
                            rawBytes
                        }
                        writeFileAtomically(targetFile, decodedBytes)
                        PlatformPaths.publishToPublicDownloads(targetFile, relSubDir, mimeForExt(pageRef.suffix))
                    }
                    val done = completedCount.incrementAndGet()
                    updateChapter(album.id, chapterTask.chapterId) {
                        it.copy(downloadedPages = done, totalPages = total)
                    }
                    pageRef.index to targetFile
                }
            }
        }.awaitAll().sortedBy { it.first }.map { it.second }

        val chSummary = ChapterSummary(id = detail.id, index = detail.sort, name = detail.name)
        var comicInfoFile: File? = null
        if (settings.exportComicInfoXml) {
            comicInfoFile = runCatching {
                MetadataAndArchiveExporter.writeComicInfoXml(chapterDir, album, chSummary, downloadedFiles.size)
            }.getOrNull()
        }
        if (settings.exportMetaJson) {
            runCatching {
                MetadataAndArchiveExporter.writeMetaJson(chapterDir, album, chSummary, downloadedFiles.size)
            }
        }

        if (settings.exportCbzArchive && downloadedFiles.isNotEmpty()) {
            val cbzName = if (isSingleChapterAlbum) {
                "${JmTextParser.sanitizeFileName("[JM${album.id}] ${JmTextParser.extractOriginalTitle(album.name)}")}.cbz"
            } else {
                "${JmTextParser.sanitizeFileName("[JM${detail.id}] 第${detail.sort}話 ${detail.name}")}.cbz"
            }
            runCatching {
                val cbz = MetadataAndArchiveExporter.exportCbz(downloadedFiles, comicInfoFile, File(chapterDir, cbzName))
                PlatformPaths.publishToPublicDownloads(cbz, relSubDir, "application/vnd.comicbook+zip")
            }
        }

        val finalTask = chapterTask.copy(
            status = DownloadStatus.COMPLETED,
            totalPages = downloadedFiles.size,
            downloadedPages = downloadedFiles.size,
            outputDir = chapterDir.absolutePath,
            errorMessage = "",
        )
        updateChapter(album.id, chapterTask.chapterId) { finalTask }
        ChapterDownloadResult(finalTask, chapterDir, downloadedFiles)
    }

    private fun resolveDownloadRoot(settings: AppSettings): File {
        val dir = File(PlatformPaths.resolveEffectiveDownloadRoot(settings.downloadRootPath))
        PlatformPaths.ensureHiddenFromMediaScan(dir)
        return dir
    }

    private fun writeFileAtomically(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: File(".")
        if (!parent.exists()) parent.mkdirs()
        val tmp = File(parent, ".jm_part_${target.name}")
        tmp.writeBytes(bytes)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
    }

    private fun mimeForExt(suffix: String): String = when (suffix.lowercase()) {
        ".jpg", ".jpeg" -> "image/jpeg"
        ".png" -> "image/png"
        ".gif" -> "image/gif"
        else -> "image/webp"
    }

    private fun upsertTask(task: DownloadAlbumTask) {
        synchronized(stateLock) {
            _tasks.update { list ->
                listOf(task) + list.filterNot { it.albumId == task.albumId }
            }
            database.upsertDownloadTask(task)
        }
    }

    private fun updateTask(albumId: String, transform: (DownloadAlbumTask) -> DownloadAlbumTask) {
        synchronized(stateLock) {
            var updated: DownloadAlbumTask? = null
            _tasks.update { list ->
                list.map {
                    if (it.albumId == albumId) {
                        transform(it).also { u -> updated = u }
                    } else it
                }
            }
            updated?.let { database.upsertDownloadTask(it) }
        }
    }

    private fun updateChapter(
        albumId: String,
        chapterId: String,
        transform: (DownloadChapterTask) -> DownloadChapterTask,
    ) {
        updateTask(albumId) { task ->
            val newChapters = task.chapters.map { ch ->
                if (ch.chapterId == chapterId) transform(ch) else ch
            }
            task.copy(
                chapters = newChapters,
                totalPages = newChapters.sumOf { it.totalPages }.coerceAtLeast(task.totalPages),
                downloadedPages = newChapters.sumOf { it.downloadedPages },
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    private fun recomputeActiveCount() {
        _activeCount.value = activeJobs.count { it.value.isActive }
    }
}
