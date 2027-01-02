package com.kryptow.epub.reader.bookreader.ui.reader

/** Seslendirilecek bir cümle ve ardından verilecek sessizlik (ms). */
data class TtsSentence(
    val text: String,
    val pauseAfterMs: Long = 0L,
)

/** Bölüm HTML'ini doğal duraklamalara sahip cümlelere böler. Android bağımlılığı yoktur. */
object TtsText {

    const val PARAGRAPH_PAUSE_MS = 350L
    const val HEADING_PAUSE_MS = 700L

    /** TTS motorlarının tek seferlik sınırı 4000 karakter; güvenli payla altında kal. */
    private const val MAX_SENTENCE_LENGTH = 3000

    private const val HEADING_MARK = '\u0001'

    private val IGNORED_BLOCKS =
        Regex("<!--.*?-->|<(script|style)\\b.*?</\\1\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val HEADING_END = Regex("</h[1-6]\\s*>", RegexOption.IGNORE_CASE)
    private val DOUBLE_BREAK = Regex("<br\\s*/?>(\\s*<br\\s*/?>)+", RegexOption.IGNORE_CASE)
    private val SINGLE_BREAK = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val BLOCK_TAG = Regex(
        "</?(p|div|li|ul|ol|h[1-6]|blockquote|tr|td|th|dt|dd|section|article|hr)(\\s[^>]*)?/?>",
        RegexOption.IGNORE_CASE,
    )
    private val ANY_TAG = Regex("<[^>]+>")
    private val WHITESPACE = Regex("[\\s\u00A0]+")
    private val ENTITY = Regex("&(#[xX][0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")

    private val NAMED_ENTITIES = mapOf(
        "nbsp" to " ", "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”",
        "laquo" to "«", "raquo" to "»", "hellip" to "…", "mdash" to "—", "ndash" to "–",
    )

    /** Noktalama (+ kapanış tırnağı) sonrası boşluk; CJK noktalamasında boşluk aranmaz. */
    private val SENTENCE_BREAK =
        Regex("(?:(?<=[.!?…])|(?<=[.!?…][\"”’»')]))\\s+|(?<=[。！？])(?![」』）])")

    private val ABBREVIATIONS = setOf(
        "dr", "prof", "doç", "av", "sn", "bkz", "vb", "vs", "örn", "yy", "hz", "st",
        "mr", "mrs", "ms", "jr", "sr", "hr", "fr", "sra", "sig", "no",
    )

    fun extractSentences(html: String): List<TtsSentence> {
        val blocks = htmlToBlocks(html)
        return blocks.flatMap { block ->
            val isHeading = block.endsWith(HEADING_MARK)
            val parts = splitSentences(block.trimEnd(HEADING_MARK).trim())
                .filter { s -> s.any { it.isLetterOrDigit() } }
            val pause = if (isHeading) HEADING_PAUSE_MS else PARAGRAPH_PAUSE_MS
            parts.mapIndexed { i, s -> TtsSentence(s, if (i == parts.lastIndex) pause else 0L) }
        }
    }

    /** Etiketlerden arındırılmış düz metin (dil algılama için). */
    fun plainText(html: String): String =
        htmlToBlocks(html).joinToString(" ") { it.trimEnd(HEADING_MARK) }

    private fun htmlToBlocks(html: String): List<String> =
        html
            .replace(IGNORED_BLOCKS, " ")
            .replace(WHITESPACE, " ")
            .replace(HEADING_END, "$HEADING_MARK\n")
            .replace(DOUBLE_BREAK, "\n")
            .replace(SINGLE_BREAK, " ")
            .replace(BLOCK_TAG, "\n")
            .replace(ANY_TAG, "")
            .split('\n')
            .map { decodeEntities(it).replace(WHITESPACE, " ").trim() }
            .filter { it.isNotEmpty() }

    private fun decodeEntities(text: String): String = ENTITY.replace(text) { m ->
        val body = m.groupValues[1]
        if (body.startsWith("#")) {
            val code = if (body[1] == 'x' || body[1] == 'X') body.substring(2).toIntOrNull(16)
            else body.substring(1).toIntOrNull()
            if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else " "
        } else {
            NAMED_ENTITIES[body] ?: m.value
        }
    }

    private fun splitSentences(block: String): List<String> {
        val merged = mutableListOf<String>()
        for (piece in block.split(SENTENCE_BREAK)) {
            val part = piece.trim()
            if (part.isEmpty()) continue
            val previous = merged.lastOrNull()
            if (previous != null && continuesSentence(previous, part)) {
                merged[merged.lastIndex] = "$previous $part"
            } else {
                merged.add(part)
            }
        }
        return merged.flatMap(::splitOverlong)
    }

    /** "Dr. Ahmet", "19. yüzyıl", "“Gel!” dedi" gibi yerlerde cümle bitmemiştir. */
    private fun continuesSentence(previous: String, next: String): Boolean {
        if (next.first().isLowerCase()) return true
        if (!previous.endsWith('.')) return false
        val lastWord = previous.dropLast(1).takeLastWhile { it.isLetterOrDigit() }
        return lastWord.lowercase() in ABBREVIATIONS ||
            (lastWord.length == 1 && lastWord[0].isUpperCase())
    }

    private fun splitOverlong(sentence: String): List<String> {
        val parts = mutableListOf<String>()
        var rest = sentence
        while (rest.length > MAX_SENTENCE_LENGTH) {
            val space = rest.lastIndexOf(' ', MAX_SENTENCE_LENGTH)
            val cut = if (space > 0) space else MAX_SENTENCE_LENGTH
            parts.add(rest.substring(0, cut).trim())
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) parts.add(rest)
        return parts
    }
}
