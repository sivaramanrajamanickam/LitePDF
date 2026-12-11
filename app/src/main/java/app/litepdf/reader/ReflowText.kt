package app.litepdf.reader

/** Pure text helpers for reflow mode and text-to-speech (JVM unit tested). */
object ReflowText {

    data class Paragraph(val text: String, val heading: Boolean = false)

    /**
     * Rebuilds paragraphs from PDF page text, which arrives as one string per visual line.
     * Joins hyphenated words, drops lone page numbers and breaks paragraphs at blank lines or
     * at short lines that end a sentence.
     */
    fun paragraphs(pageText: String): List<Paragraph> {
        val lines = pageText.replace("\r\n", "\n").replace('\r', '\n').split('\n').map { it.trim() }
        val content = lines.filter { it.isNotEmpty() }
        if (content.isEmpty()) return emptyList()
        val lengths = content.map { it.length }.sorted()
        val typical = lengths[(lengths.size * 3) / 4].coerceAtLeast(20)

        val out = ArrayList<Paragraph>()
        val sb = StringBuilder()
        fun flush() {
            val t = sb.toString().replace(Regex("\\s+"), " ").trim()
            if (t.isNotEmpty()) out += Paragraph(t, heading = looksLikeHeading(t))
            sb.setLength(0)
        }
        var prev: String? = null
        for (line in lines) {
            if (line.isEmpty()) { flush(); prev = null; continue }
            if (line.matches(Regex("^[\\divxlcIVXLC]{1,6}$"))) continue // page numbers
            val p = prev
            if (p != null) {
                val endsSentence = p.last() in ".!?:\"”’)"
                val shortPrev = p.length < typical * 0.7
                val startsNew = line.first().isUpperCase() || line.first().isDigit() || line.first() in "•-–—\"“"
                if (endsSentence && shortPrev && startsNew) flush()
                else if (looksLikeHeading(p) && p.length < typical * 0.6) flush()
            }
            if (sb.isNotEmpty()) {
                if (sb.endsWith("-") && sb.length > 1 && sb[sb.length - 2].isLetter() && line.first().isLowerCase()) sb.setLength(sb.length - 1)
                else sb.append(' ')
            }
            sb.append(line)
            prev = line
        }
        flush()
        return out
    }

    private fun looksLikeHeading(t: String): Boolean {
        if (t.length > 80 || t.length < 2) return false
        if (t.last() in ".,;") return false
        val letters = t.filter { it.isLetter() }
        if (letters.isEmpty()) return false
        val upper = letters.count { it.isUpperCase() }.toFloat() / letters.length
        return upper > 0.8f || Regex("^(chapter|part|section|appendix)\\b", RegexOption.IGNORE_CASE).containsMatchIn(t)
    }

    /** Splits a paragraph into sentences; returns start/end offsets so the UI can highlight them. */
    fun sentences(text: String): List<IntRange> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<IntRange>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '.' || c == '!' || c == '?' || c == '…') {
                var j = i + 1
                while (j < text.length && text[j] in "\"”’)]") j++
                val atEnd = j >= text.length
                val nextIsSpace = !atEnd && text[j].isWhitespace()
                if (atEnd || nextIsSpace) {
                    val word = text.substring(lastSpace(text, i) + 1, i + 1)
                    val abbreviation = c == '.' && (word.lowercase() in ABBREVIATIONS || (word.length == 2 && word[0].isUpperCase()))
                    if (!abbreviation) {
                        out += trimRange(text, start, j)
                        start = j
                        i = j
                        continue
                    }
                }
            }
            i++
        }
        if (start < text.length) out += trimRange(text, start, text.length)
        return out.filter { !it.isEmpty() }
    }

    private fun lastSpace(t: String, from: Int): Int {
        var k = from
        while (k >= 0 && !t[k].isWhitespace()) k--
        return k
    }

    private fun trimRange(t: String, s: Int, e: Int): IntRange {
        var a = s; var b = e
        while (a < b && t[a].isWhitespace()) a++
        while (b > a && t[b - 1].isWhitespace()) b--
        return a until b
    }

    private val ABBREVIATIONS = setOf("mr.", "mrs.", "ms.", "dr.", "prof.", "st.", "vs.", "etc.", "e.g.", "i.e.", "fig.", "no.", "vol.", "pp.", "p.", "ch.")

    /** Expands a tap position to the surrounding word: returns [start, end). */
    fun wordAt(text: String, index: Int): IntRange? {
        if (text.isEmpty()) return null
        var i = index.coerceIn(0, text.length - 1)
        if (!text[i].isLetterOrDigit()) {
            if (i > 0 && text[i - 1].isLetterOrDigit()) i-- else return null
        }
        var s = i; var e = i + 1
        while (s > 0 && (text[s - 1].isLetterOrDigit() || text[s - 1] == '\'' || text[s - 1] == '-')) s--
        while (e < text.length && (text[e].isLetterOrDigit() || text[e] == '\'' || text[e] == '-')) e++
        return s until e
    }
}
