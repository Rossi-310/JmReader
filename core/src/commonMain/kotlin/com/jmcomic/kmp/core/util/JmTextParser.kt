package com.jmcomic.kmp.core.util

object JmTextParser {
    private val patternUrlId = Regex("""(?:photos?|albums?)/(\d+)""")
    private val patternQueryId = Regex("""[?&]id=(\d+)""")
    private val patternMixedDigits = Regex("""\d{4,8}""")
    private val patternJmPrefix = Regex("""(?i)JM\s*(\d+)""")
    private val patternScrambleId = Regex("""var\s+scramble_id\s*=\s*(\d+)\s*;""")

    private val bracketMap = mapOf(
        '(' to ')',
        '[' to ']',
        '【' to '】',
        '（' to '）',
    )

    private val forbiddenFileChars = setOf('\\', '/', ':', '*', '?', '"', '<', '>', '|', '\n', '\r', '\t')

    fun parseJmId(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        if (text.all { it.isDigit() }) return text

        patternJmPrefix.find(text)?.let { return it.groupValues[1] }
        patternUrlId.find(text)?.let { return it.groupValues[1] }
        patternQueryId.find(text)?.let { return it.groupValues[1] }
        return null
    }

    /**
     * 类似原版 `jmv` 命令：从任意粘贴的混合文本中提取可能的禁漫车号（如 "350谁还没看过234" -> "350234"）。
     */
    fun extractJmIdsFromMixedText(text: String): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()

        val found = LinkedHashSet<String>()
        parseJmId(trimmed)?.let { found.add(it) }
        patternJmPrefix.findAll(trimmed).forEach { found.add(it.groupValues[1]) }
        patternUrlId.findAll(trimmed).forEach { found.add(it.groupValues[1]) }

        if (found.isEmpty()) {
            val allDigits = buildString {
                for (ch in trimmed) if (ch.isDigit()) append(ch)
            }
            if (allDigits.length in 4..8) {
                found.add(allDigits)
            } else {
                patternMixedDigits.findAll(trimmed).forEach { found.add(it.value) }
            }
        }
        return found.toList()
    }

    fun extractScrambleId(htmlOrText: String): Int? =
        patternScrambleId.find(htmlOrText)?.groupValues?.get(1)?.toIntOrNull()

    fun extractOriginalTitle(title: String): String {
        val tokens = tokenizeBrackets(title)
        for (token in tokens) {
            if (token.isNotEmpty() && token[0] !in bracketMap) {
                return token
            }
        }
        return title.trim()
    }

    fun tokenizeBrackets(title: String): List<String> {
        val s = title.trim()
        val result = mutableListOf<String>()
        val buffer = StringBuilder()
        var i = 0
        val len = s.length

        fun flush(explicit: String? = null) {
            val token = (explicit ?: buffer.toString()).trim()
            if (explicit == null) buffer.setLength(0)
            if (token.isNotEmpty()) result.add(token)
        }

        fun findMatchingRight(open: Char, start: Int): Int {
            val stack = ArrayDeque<Char>()
            stack.addLast(open)
            var j = start + 1
            while (j < len && stack.isNotEmpty()) {
                val c = s[j]
                if (c in bracketMap) {
                    stack.addLast(c)
                } else if (c == bracketMap[stack.last()]) {
                    stack.removeLast()
                }
                j++
            }
            return if (stack.isEmpty()) j else -1
        }

        while (i < len) {
            val c = s[i]
            if (c in bracketMap) {
                flush()
                val right = findMatchingRight(c, i)
                if (right == -1) {
                    buffer.append(c)
                    i++
                } else {
                    flush(s.substring(i, right))
                    i = right
                }
            } else {
                buffer.append(c)
                i++
            }
        }
        flush()
        return result
    }

    fun sanitizeFileName(raw: String, maxLength: Int = 85): String {
        val cleaned = buildString(raw.length) {
            for (c in raw.trim()) {
                append(if (c in forbiddenFileChars || c.code < 0x20) '_' else c)
            }
        }.trim().trimEnd('.', ' ')

        val normalized = if (cleaned.isEmpty()) "untitled" else cleaned
        val limited = if (normalized.length > maxLength) {
            normalized.substring(0, maxLength).trimEnd('.', ' ')
        } else {
            normalized
        }
        return if (limited.isEmpty()) "untitled" else limited
    }

    fun normalizeDomain(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val withoutProto = trimmed
            .removePrefix("https://")
            .removePrefix("http://")
        return withoutProto.substringBefore('/').trim()
    }

    fun formatAlbumUrl(albumId: String, domain: String = "18comic.vip"): String =
        "https://${normalizeDomain(domain)}/album/$albumId/"

    fun formatSingleChapterDirName(albumId: String, title: String): String =
        sanitizeFileName("[JM$albumId] ${extractOriginalTitle(title)}", maxLength = 80)

    fun formatAlbumRootDirName(albumId: String, title: String): String =
        sanitizeFileName("[JM$albumId] ${extractOriginalTitle(title)}", maxLength = 80)

    fun formatChapterDirName(index: Int, title: String): String {
        val label = if (title.isBlank()) "第${index}話" else "第${index}話 ${title.trim()}"
        return sanitizeFileName(label, maxLength = 75)
    }
}
