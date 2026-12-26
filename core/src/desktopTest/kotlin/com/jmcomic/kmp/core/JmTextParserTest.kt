package com.jmcomic.kmp.core

import com.jmcomic.kmp.core.util.JmTextParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JmTextParserTest {
    @Test
    fun parsesJmIdsFromVariousInputs() {
        assertEquals("350234", JmTextParser.parseJmId("350234"))
        assertEquals("350234", JmTextParser.parseJmId("JM350234"))
        assertEquals("350234", JmTextParser.parseJmId("jm 350234"))
        assertEquals("412038", JmTextParser.parseJmId("https://18comic.vip/photo/412038/"))
        assertEquals("412038", JmTextParser.parseJmId("https://18comic.vip/album?id=412038"))
    }

    @Test
    fun extractsMixedTextJmIdLikeJmv() {
        val ids = JmTextParser.extractJmIdsFromMixedText("350谁还没看过234")
        assertEquals(listOf("350234"), ids)
    }

    @Test
    fun extractsOriginalTitleSkippingBrackets() {
        val title = "[漢化組] (C99) [作者名（123）] 真正的标题 (原作) [中國翻譯]"
        assertEquals("真正的标题", JmTextParser.extractOriginalTitle(title))
    }

    @Test
    fun sanitizesWindowsForbiddenFileNameChars() {
        val dirty = """A/B\C:D*E?F"G<H>I|J... """
        val safe = JmTextParser.sanitizeFileName(dirty)
        assertFalse(safe.contains('/'))
        assertFalse(safe.contains('\\'))
        assertFalse(safe.contains(':'))
        assertFalse(safe.contains('*'))
        assertFalse(safe.contains('?'))
        assertFalse(safe.endsWith('.'))
        assertTrue(safe.isNotBlank())
    }
}
