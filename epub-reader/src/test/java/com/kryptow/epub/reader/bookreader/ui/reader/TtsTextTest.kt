package com.kryptow.epub.reader.bookreader.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsTextTest {

    private fun texts(html: String) = TtsText.extractSentences(html).map { it.text }

    @Test
    fun `heading is separate and followed by a longer pause`() {
        assertEquals(
            listOf(
                TtsSentence("Birinci Bölüm", TtsText.HEADING_PAUSE_MS),
                TtsSentence("Hava soğuktu."),
                TtsSentence("Kar yağıyordu.", TtsText.PARAGRAPH_PAUSE_MS),
            ),
            TtsText.extractSentences("<h1 class=\"t\">Birinci <b>Bölüm</b></h1><p>Hava soğuktu. Kar\n yağıyordu.</p>"),
        )
    }

    @Test
    fun `short sentences are kept and ornaments dropped`() {
        assertEquals(listOf("Evet.", "Hayır!"), texts("<p>Evet. Hayır!</p><p>* * *</p>"))
    }

    @Test
    fun `abbreviations ordinals and quoted speech do not split`() {
        assertEquals(
            listOf("Dr. Ahmet 19. yüzyılı anlattı.", "“Gel!” dedi.", "“Olmaz.”", "Sonra gitti."),
            texts("<p>Dr. Ahmet 19. yüzyılı anlattı. “Gel!” dedi. “Olmaz.” Sonra gitti.</p>"),
        )
    }

    @Test
    fun `entities are decoded and scripts ignored`() {
        assertEquals(
            listOf("Ali’nin evi & bahçesi…"),
            texts("<style>p { a: b }</style><p>Ali&#8217;nin&nbsp;evi &amp; bah&#xE7;esi&hellip;</p>"),
        )
    }

    @Test
    fun `overlong sentence stays below engine limit`() {
        val parts = texts("<p>" + "kelime ".repeat(2000) + "</p>")
        assertTrue(parts.size > 1 && parts.all { it.length < 4000 })
        assertEquals(2000, parts.sumOf { it.split(" ").size })
    }
}
