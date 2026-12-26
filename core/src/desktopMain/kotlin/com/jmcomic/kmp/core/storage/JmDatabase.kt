package com.jmcomic.kmp.core.storage

import com.jmcomic.kmp.core.model.AppSettings
import com.jmcomic.kmp.core.model.DownloadAlbumTask
import com.jmcomic.kmp.core.model.LocalAlbumEntry
import com.jmcomic.kmp.core.model.ReadingProgress
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

private class DesktopSqliteDatabase(dbPath: String) : JmDatabase {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val connection: Connection
    private val lock = Any()

    init {
        val file = File(dbPath)
        file.parentFile?.mkdirs()
        Class.forName("org.sqlite.JDBC")
        connection = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
        synchronized(lock) {
            connection.createStatement().use { stmt ->
                stmt.execute("PRAGMA journal_mode=WAL;")
                stmt.execute("PRAGMA synchronous=NORMAL;")
                stmt.execute(
                    """
                    CREATE TABLE IF NOT EXISTS download_tasks (
                        album_id TEXT PRIMARY KEY,
                        status TEXT NOT NULL,
                        updated_at INTEGER NOT NULL,
                        payload_json TEXT NOT NULL
                    );
                    """.trimIndent()
                )
                stmt.execute(
                    """
                    CREATE TABLE IF NOT EXISTS local_library (
                        album_id TEXT PRIMARY KEY,
                        downloaded_at INTEGER NOT NULL,
                        payload_json TEXT NOT NULL
                    );
                    """.trimIndent()
                )
                stmt.execute(
                    """
                    CREATE TABLE IF NOT EXISTS reading_progress (
                        album_id TEXT PRIMARY KEY,
                        updated_at INTEGER NOT NULL,
                        payload_json TEXT NOT NULL
                    );
                    """.trimIndent()
                )
                stmt.execute(
                    """
                    CREATE TABLE IF NOT EXISTS kv_store (
                        k TEXT PRIMARY KEY,
                        v TEXT NOT NULL
                    );
                    """.trimIndent()
                )
            }
        }
    }

    override fun upsertDownloadTask(task: DownloadAlbumTask) {
        val payload = json.encodeToString(task)
        synchronized(lock) {
            connection.prepareStatement(
                """
                INSERT INTO download_tasks(album_id, status, updated_at, payload_json)
                VALUES(?, ?, ?, ?)
                ON CONFLICT(album_id) DO UPDATE SET
                    status=excluded.status,
                    updated_at=excluded.updated_at,
                    payload_json=excluded.payload_json
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, task.albumId)
                ps.setString(2, task.status.name)
                ps.setLong(3, task.updatedAt)
                ps.setString(4, payload)
                ps.executeUpdate()
            }
        }
    }

    override fun getAllDownloadTasks(): List<DownloadAlbumTask> = synchronized(lock) {
        val list = mutableListOf<DownloadAlbumTask>()
        connection.prepareStatement("SELECT payload_json FROM download_tasks ORDER BY updated_at DESC").use { ps ->
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    runCatching { json.decodeFromString<DownloadAlbumTask>(rs.getString(1)) }
                        .getOrNull()?.let { list.add(it) }
                }
            }
        }
        list
    }

    override fun deleteDownloadTask(albumId: String) {
        synchronized(lock) {
            connection.prepareStatement("DELETE FROM download_tasks WHERE album_id = ?").use { ps ->
                ps.setString(1, albumId)
                ps.executeUpdate()
            }
        }
    }

    override fun upsertLocalAlbum(entry: LocalAlbumEntry) {
        val payload = json.encodeToString(entry)
        synchronized(lock) {
            connection.prepareStatement(
                """
                INSERT INTO local_library(album_id, downloaded_at, payload_json)
                VALUES(?, ?, ?)
                ON CONFLICT(album_id) DO UPDATE SET
                    downloaded_at=excluded.downloaded_at,
                    payload_json=excluded.payload_json
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, entry.albumId)
                ps.setLong(2, entry.downloadedAt)
                ps.setString(3, payload)
                ps.executeUpdate()
            }
        }
    }

    override fun getAllLocalAlbums(): List<LocalAlbumEntry> = synchronized(lock) {
        val list = mutableListOf<LocalAlbumEntry>()
        connection.prepareStatement("SELECT payload_json FROM local_library ORDER BY downloaded_at DESC").use { ps ->
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    runCatching { json.decodeFromString<LocalAlbumEntry>(rs.getString(1)) }
                        .getOrNull()?.let { list.add(it) }
                }
            }
        }
        list
    }

    override fun getLocalAlbum(albumId: String): LocalAlbumEntry? = synchronized(lock) {
        connection.prepareStatement("SELECT payload_json FROM local_library WHERE album_id = ?").use { ps ->
            ps.setString(1, albumId)
            ps.executeQuery().use { rs ->
                if (rs.next()) {
                    runCatching { json.decodeFromString<LocalAlbumEntry>(rs.getString(1)) }.getOrNull()
                } else null
            }
        }
    }

    override fun deleteLocalAlbum(albumId: String) {
        synchronized(lock) {
            connection.prepareStatement("DELETE FROM local_library WHERE album_id = ?").use { ps ->
                ps.setString(1, albumId)
                ps.executeUpdate()
            }
        }
    }

    override fun upsertReadingProgress(progress: ReadingProgress) {
        val payload = json.encodeToString(progress)
        synchronized(lock) {
            connection.prepareStatement(
                """
                INSERT INTO reading_progress(album_id, updated_at, payload_json)
                VALUES(?, ?, ?)
                ON CONFLICT(album_id) DO UPDATE SET
                    updated_at=excluded.updated_at,
                    payload_json=excluded.payload_json
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, progress.albumId)
                ps.setLong(2, progress.updatedAt)
                ps.setString(3, payload)
                ps.executeUpdate()
            }
        }
    }

    override fun getReadingProgress(albumId: String): ReadingProgress? = synchronized(lock) {
        connection.prepareStatement("SELECT payload_json FROM reading_progress WHERE album_id = ?").use { ps ->
            ps.setString(1, albumId)
            ps.executeQuery().use { rs ->
                if (rs.next()) {
                    runCatching { json.decodeFromString<ReadingProgress>(rs.getString(1)) }.getOrNull()
                } else null
            }
        }
    }

    override fun getAllReadingProgress(): List<ReadingProgress> = synchronized(lock) {
        val list = mutableListOf<ReadingProgress>()
        connection.prepareStatement("SELECT payload_json FROM reading_progress ORDER BY updated_at DESC").use { ps ->
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    runCatching { json.decodeFromString<ReadingProgress>(rs.getString(1)) }
                        .getOrNull()?.let { list.add(it) }
                }
            }
        }
        list
    }

    override fun saveSettings(settings: AppSettings) {
        val payload = json.encodeToString(settings)
        synchronized(lock) {
            connection.prepareStatement(
                """
                INSERT INTO kv_store(k, v) VALUES('app_settings', ?)
                ON CONFLICT(k) DO UPDATE SET v=excluded.v
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, payload)
                ps.executeUpdate()
            }
        }
    }

    override fun loadSettings(): AppSettings? = synchronized(lock) {
        connection.prepareStatement("SELECT v FROM kv_store WHERE k = 'app_settings'").use { ps ->
            ps.executeQuery().use { rs ->
                if (rs.next()) {
                    runCatching { json.decodeFromString<AppSettings>(rs.getString(1)) }.getOrNull()
                } else null
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            runCatching { connection.close() }
        }
    }
}

actual fun createJmDatabase(dbPath: String): JmDatabase = DesktopSqliteDatabase(dbPath)
