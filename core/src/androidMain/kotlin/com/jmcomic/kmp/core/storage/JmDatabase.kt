package com.jmcomic.kmp.core.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.jmcomic.kmp.core.model.AppSettings
import com.jmcomic.kmp.core.model.DownloadAlbumTask
import com.jmcomic.kmp.core.model.LocalAlbumEntry
import com.jmcomic.kmp.core.model.ReadingProgress
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object AndroidCoreContext {
    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun requireContext(): Context =
        appContext ?: error("AndroidCoreContext.init(context) 尚未调用")
}

private class AndroidSqliteDatabase(
    context: Context,
    dbName: String,
) : SQLiteOpenHelper(context, dbName, null, 1), JmDatabase {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS download_tasks (
                album_id TEXT PRIMARY KEY,
                status TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                payload_json TEXT NOT NULL
            );
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS local_library (
                album_id TEXT PRIMARY KEY,
                downloaded_at INTEGER NOT NULL,
                payload_json TEXT NOT NULL
            );
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS reading_progress (
                album_id TEXT PRIMARY KEY,
                updated_at INTEGER NOT NULL,
                payload_json TEXT NOT NULL
            );
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS kv_store (
                k TEXT PRIMARY KEY,
                v TEXT NOT NULL
            );
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    override fun upsertDownloadTask(task: DownloadAlbumTask) {
        val values = ContentValues().apply {
            put("album_id", task.albumId)
            put("status", task.status.name)
            put("updated_at", task.updatedAt)
            put("payload_json", json.encodeToString(task))
        }
        writableDatabase.insertWithOnConflict("download_tasks", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun getAllDownloadTasks(): List<DownloadAlbumTask> {
        val list = mutableListOf<DownloadAlbumTask>()
        readableDatabase.rawQuery(
            "SELECT payload_json FROM download_tasks ORDER BY updated_at DESC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching { json.decodeFromString<DownloadAlbumTask>(cursor.getString(0)) }
                    .getOrNull()?.let { list.add(it) }
            }
        }
        return list
    }

    override fun deleteDownloadTask(albumId: String) {
        writableDatabase.delete("download_tasks", "album_id = ?", arrayOf(albumId))
    }

    override fun upsertLocalAlbum(entry: LocalAlbumEntry) {
        val values = ContentValues().apply {
            put("album_id", entry.albumId)
            put("downloaded_at", entry.downloadedAt)
            put("payload_json", json.encodeToString(entry))
        }
        writableDatabase.insertWithOnConflict("local_library", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun getAllLocalAlbums(): List<LocalAlbumEntry> {
        val list = mutableListOf<LocalAlbumEntry>()
        readableDatabase.rawQuery(
            "SELECT payload_json FROM local_library ORDER BY downloaded_at DESC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching { json.decodeFromString<LocalAlbumEntry>(cursor.getString(0)) }
                    .getOrNull()?.let { list.add(it) }
            }
        }
        return list
    }

    override fun getLocalAlbum(albumId: String): LocalAlbumEntry? {
        readableDatabase.rawQuery(
            "SELECT payload_json FROM local_library WHERE album_id = ?",
            arrayOf(albumId),
        ).use { cursor ->
            return if (cursor.moveToFirst()) {
                runCatching { json.decodeFromString<LocalAlbumEntry>(cursor.getString(0)) }.getOrNull()
            } else null
        }
    }

    override fun deleteLocalAlbum(albumId: String) {
        writableDatabase.delete("local_library", "album_id = ?", arrayOf(albumId))
    }

    override fun upsertReadingProgress(progress: ReadingProgress) {
        val values = ContentValues().apply {
            put("album_id", progress.albumId)
            put("updated_at", progress.updatedAt)
            put("payload_json", json.encodeToString(progress))
        }
        writableDatabase.insertWithOnConflict("reading_progress", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun getReadingProgress(albumId: String): ReadingProgress? {
        readableDatabase.rawQuery(
            "SELECT payload_json FROM reading_progress WHERE album_id = ?",
            arrayOf(albumId),
        ).use { cursor ->
            return if (cursor.moveToFirst()) {
                runCatching { json.decodeFromString<ReadingProgress>(cursor.getString(0)) }.getOrNull()
            } else null
        }
    }

    override fun getAllReadingProgress(): List<ReadingProgress> {
        val list = mutableListOf<ReadingProgress>()
        readableDatabase.rawQuery(
            "SELECT payload_json FROM reading_progress ORDER BY updated_at DESC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching { json.decodeFromString<ReadingProgress>(cursor.getString(0)) }
                    .getOrNull()?.let { list.add(it) }
            }
        }
        return list
    }

    override fun saveSettings(settings: AppSettings) {
        val values = ContentValues().apply {
            put("k", "app_settings")
            put("v", json.encodeToString(settings))
        }
        writableDatabase.insertWithOnConflict("kv_store", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun loadSettings(): AppSettings? {
        readableDatabase.rawQuery("SELECT v FROM kv_store WHERE k = 'app_settings'", null).use { cursor ->
            return if (cursor.moveToFirst()) {
                runCatching { json.decodeFromString<AppSettings>(cursor.getString(0)) }.getOrNull()
            } else null
        }
    }
}

actual fun createJmDatabase(dbPath: String): JmDatabase =
    AndroidSqliteDatabase(AndroidCoreContext.requireContext(), dbPath)
