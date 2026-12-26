package com.jmcomic.kmp.core.storage

import com.jmcomic.kmp.core.model.AppSettings
import com.jmcomic.kmp.core.model.DownloadAlbumTask
import com.jmcomic.kmp.core.model.LocalAlbumEntry
import com.jmcomic.kmp.core.model.ReadingProgress

interface JmDatabase {
    fun upsertDownloadTask(task: DownloadAlbumTask)
    fun getAllDownloadTasks(): List<DownloadAlbumTask>
    fun deleteDownloadTask(albumId: String)

    fun upsertLocalAlbum(entry: LocalAlbumEntry)
    fun getAllLocalAlbums(): List<LocalAlbumEntry>
    fun getLocalAlbum(albumId: String): LocalAlbumEntry?
    fun deleteLocalAlbum(albumId: String)

    fun upsertReadingProgress(progress: ReadingProgress)
    fun getReadingProgress(albumId: String): ReadingProgress?
    fun getAllReadingProgress(): List<ReadingProgress>

    fun saveSettings(settings: AppSettings)
    fun loadSettings(): AppSettings?

    fun close()
}

expect fun createJmDatabase(dbPath: String): JmDatabase
