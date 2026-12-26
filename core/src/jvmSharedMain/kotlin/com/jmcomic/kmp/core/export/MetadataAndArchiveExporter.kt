package com.jmcomic.kmp.core.export

import com.jmcomic.kmp.core.model.AlbumDetail
import com.jmcomic.kmp.core.model.ChapterSummary
import com.jmcomic.kmp.core.util.JmTextParser
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Serializable
data class LocalMetaJson(
    val schemaVersion: Int = 1,
    val albumId: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val actors: List<String> = emptyList(),
    val works: List<String> = emptyList(),
    val description: String = "",
    val pubDate: String = "",
    val chapterId: String? = null,
    val chapterIndex: Int? = null,
    val chapterTitle: String? = null,
    val pageCount: Int = 0,
    val webUrl: String = "",
)

object MetadataAndArchiveExporter {
    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    fun writeComicInfoXml(
        targetDir: File,
        album: AlbumDetail,
        chapter: ChapterSummary? = null,
        pageCount: Int,
    ): File {
        if (!targetDir.exists()) targetDir.mkdirs()
        val file = File(targetDir, "ComicInfo.xml")
        val title = if (chapter != null && !album.isSingleChapter) chapter.displayTitle else album.name
        val xml = buildString {
            appendLine("""<?xml version="1.0" encoding="utf-8"?>""")
            appendLine("""<ComicInfo xmlns:xsd="http://www.w3.org/2001/XMLSchema" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">""")
            appendLine("  <Title>${escapeXml(title)}</Title>")
            appendLine("  <Series>${escapeXml(album.name)}</Series>")
            if (chapter != null) {
                appendLine("  <Number>${chapter.index}</Number>")
            }
            if (album.description.isNotBlank()) {
                appendLine("  <Summary>${escapeXml(album.description)}</Summary>")
            }
            if (album.authors.isNotEmpty()) {
                appendLine("  <Writer>${escapeXml(album.authors.joinToString(", "))}</Writer>")
            }
            if (album.actors.isNotEmpty()) {
                appendLine("  <Characters>${escapeXml(album.actors.joinToString(", "))}</Characters>")
            }
            val genres = (album.works + album.tags).distinct()
            if (genres.isNotEmpty()) {
                appendLine("  <Genre>${escapeXml(genres.joinToString(", "))}</Genre>")
            }
            appendLine("  <Web>${escapeXml(JmTextParser.formatAlbumUrl(album.id))}</Web>")
            appendLine("  <PageCount>$pageCount</PageCount>")
            appendLine("  <LanguageISO>zh</LanguageISO>")
            appendLine("</ComicInfo>")
        }
        file.writeText(xml, Charsets.UTF_8)
        return file
    }

    fun writeMetaJson(
        targetDir: File,
        album: AlbumDetail,
        chapter: ChapterSummary? = null,
        pageCount: Int,
    ): File {
        if (!targetDir.exists()) targetDir.mkdirs()
        val file = File(targetDir, "meta_jm.json")
        val meta = LocalMetaJson(
            albumId = album.id,
            title = album.name,
            authors = album.authors,
            tags = album.tags,
            actors = album.actors,
            works = album.works,
            description = album.description,
            pubDate = album.pubDate,
            chapterId = chapter?.id,
            chapterIndex = chapter?.index,
            chapterTitle = chapter?.name,
            pageCount = pageCount,
            webUrl = JmTextParser.formatAlbumUrl(album.id),
        )
        file.writeText(prettyJson.encodeToString(meta), Charsets.UTF_8)
        return file
    }

    fun exportCbz(
        imageFiles: List<File>,
        comicInfoFile: File?,
        outputCbz: File,
    ): File {
        val parent = outputCbz.parentFile ?: File(".")
        if (!parent.exists()) parent.mkdirs()
        val tmp = File(parent, ".jm_cbz_tmp_${outputCbz.name}")
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tmp), 64 * 1024)).use { zos ->
                // 图片已压缩，使用低压缩率/存储提升打包速度
                zos.setLevel(Deflater.NO_COMPRESSION)
                for (img in imageFiles) {
                    if (!img.isFile) continue
                    zos.putNextEntry(ZipEntry(img.name))
                    img.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
                if (comicInfoFile != null && comicInfoFile.isFile) {
                    zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                    zos.putNextEntry(ZipEntry("ComicInfo.xml"))
                    comicInfoFile.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            if (outputCbz.exists()) outputCbz.delete()
            tmp.renameTo(outputCbz)
            return outputCbz
        } catch (t: Throwable) {
            if (tmp.exists()) tmp.delete()
            throw t
        }
    }

    private fun escapeXml(input: String): String =
        input.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
}
