package com.kryptow.epub.reader.bookreader.ui.reader

import com.kryptow.epub.reader.bookreader.epub.model.EpubBook
import com.kryptow.epub.reader.bookreader.epub.model.EpubChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TtsLanguageTest {

    private val turkish = "Adam eve geldi ve bir süre bekledi, ama kimse yoktu. Bu çok garip bir durumdu. ".repeat(5)
    private val english = "The man came to the house and waited, but it was empty. He had not seen her. ".repeat(5)

    private fun book(text: String, language: String?) = EpubBook(
        title = "", author = "", filePath = "", language = language,
        chapters = listOf(EpubChapter(0, "", "<p>$text</p>", "")),
    )

    @Test
    fun `text overrides wrong metadata`() {
        assertEquals("tr", TtsLanguage.resolve(null, book(turkish, "en")))
        assertEquals("en", TtsLanguage.resolve(null, book(english, null)))
    }

    @Test
    fun `user choice wins`() {
        assertEquals("de", TtsLanguage.resolve("de", book(turkish, "tr")))
    }

    @Test
    fun `metadata is used when text is inconclusive or language is not detectable`() {
        assertEquals("tr", TtsLanguage.resolve(null, book("Kısa.", "tr-TR")))
        assertEquals("pt", TtsLanguage.resolve(null, book(english, "pt-BR")))
    }

    @Test
    fun `language tags are normalized`() {
        assertEquals("tr", TtsLanguage.normalize("tur"))
        assertEquals("en", TtsLanguage.normalize("EN_us"))
        assertNull(TtsLanguage.normalize("undefined"))
        assertNull(TtsLanguage.normalize("und"))
    }
}
