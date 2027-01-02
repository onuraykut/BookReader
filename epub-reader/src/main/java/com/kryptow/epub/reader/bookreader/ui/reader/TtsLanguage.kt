package com.kryptow.epub.reader.bookreader.ui.reader

import com.kryptow.epub.reader.bookreader.epub.model.EpubBook
import java.util.Locale

/** Kitabın okunacağı dili belirler. */
object TtsLanguage {

    private const val SAMPLE_LENGTH = 6_000
    private const val MIN_STOPWORD_HITS = 12

    private val STOPWORDS: Map<String, Set<String>> = mapOf(
        "tr" to setOf("ve", "bir", "bu", "için", "ama", "gibi", "çok", "daha", "sonra", "olarak", "değil", "ne", "kadar", "onun", "her", "diye", "ile", "vardı"),
        "en" to setOf("the", "and", "of", "to", "was", "that", "he", "she", "it", "with", "his", "her", "for", "had", "not", "is", "you"),
        "de" to setOf("der", "die", "und", "das", "ist", "nicht", "ich", "sie", "er", "mit", "ein", "eine", "den", "war", "auf", "zu"),
        "fr" to setOf("le", "les", "et", "des", "une", "est", "dans", "qui", "pas", "pour", "il", "elle", "je", "vous", "du", "au"),
        "es" to setOf("el", "los", "las", "y", "una", "por", "con", "no", "su", "del", "se", "lo", "pero", "como", "más", "había"),
        "it" to setOf("il", "gli", "e", "di", "che", "non", "una", "per", "con", "della", "si", "era", "sono", "ma", "più", "nel"),
    )

    /**
     * Öncelik: kullanıcının bu kitap için seçimi → metinden algılama → EPUB metadata'sı → cihaz dili.
     *
     * Metin, metadata'dan önce gelir çünkü dönüştürülmüş EPUB'larda `dc:language` sıkça
     * yanlıştır ("en"). Ancak metadata algılayıcının tanımadığı bir dilse (ör. Portekizce)
     * benzer bir dille karıştırmamak için metadata'ya güvenilir.
     */
    fun resolve(savedLanguage: String?, book: EpubBook): String {
        savedLanguage?.let { return it }
        val metadata = normalize(book.language)
        if (metadata != null && metadata !in DETECTABLE) return metadata
        return detect(sampleText(book)) ?: metadata ?: Locale.getDefault().language
    }

    /** "tr-TR", "TR", "tur" → "tr"; tanınmayan/boş değerler → null. */
    fun normalize(tag: String?): String? {
        val primary = tag?.trim()?.lowercase(Locale.ROOT)?.split('-', '_')?.first().orEmpty()
        return when (primary.length) {
            2 -> primary
            3 -> ISO2_BY_ISO3[primary]
            else -> null
        }
    }

    fun detect(text: String): String? {
        val letters = text.count { it.isLetter() }
        if (letters == 0) return null
        fun share(vararg blocks: Character.UnicodeBlock) =
            text.count { Character.UnicodeBlock.of(it) in blocks }.toFloat() / letters

        if (share(Character.UnicodeBlock.HIRAGANA, Character.UnicodeBlock.KATAKANA) > 0.1f) return "ja"
        if (share(Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS) > 0.5f) return "zh"
        // Kiril ve Arap alfabesi birden çok dilde kullanılır; kararı metadata verir.

        val words = text.lowercase(Locale.ROOT).split(Regex("[^\\p{L}]+"))
        val scores = STOPWORDS
            .map { (lang, stopwords) -> lang to words.count { it in stopwords } }
            .sortedByDescending { it.second }
        val (best, hits) = scores[0]
        return best.takeIf { hits >= MIN_STOPWORD_HITS && hits >= scores[1].second * 1.5f }
    }

    fun toLocale(code: String): Locale = when (code) {
        "tr" -> Locale("tr", "TR")
        "es" -> Locale("es", "ES")
        "ru" -> Locale("ru", "RU")
        "ar" -> Locale("ar", "SA")
        else -> Locale(code)
    }

    /** Kapak/künye yerine gövde metnini yakalamak için kitabın ortasından örnek alır. */
    private fun sampleText(book: EpubBook): String {
        val sample = StringBuilder()
        val middle = book.chapters.size / 2
        for (chapter in book.chapters.drop(middle) + book.chapters.take(middle)) {
            sample.append(TtsText.plainText(chapter.content).take(SAMPLE_LENGTH)).append(' ')
            if (sample.length >= SAMPLE_LENGTH) break
        }
        return sample.toString()
    }

    private val DETECTABLE = STOPWORDS.keys + setOf("ja", "zh")

    private val ISO2_BY_ISO3: Map<String, String> by lazy {
        val map = mutableMapOf<String, String>()
        for (code in Locale.getISOLanguages()) {
            runCatching { Locale(code).isO3Language }.getOrNull()?.let { map[it] = code }
        }
        map += mapOf("ger" to "de", "fre" to "fr", "chi" to "zh", "dut" to "nl")
        map
    }
}
