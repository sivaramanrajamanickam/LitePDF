package app.litepdf

import app.litepdf.compress.CompressOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sanity checks on the bundled sample PDF used for manual and automated testing. */
class SamplePdfTest {
    private val bytes = javaClass.classLoader!!.getResourceAsStream("sample.pdf")!!.readBytes()
    private val text = String(bytes, Charsets.ISO_8859_1)

    @Test fun isAPdf() {
        assertTrue(text.startsWith("%PDF-1."))
        assertTrue(text.trimEnd().endsWith("%%EOF"))
    }

    @Test fun hasThreePagesAndAnOutline() {
        val pages = Regex("/Type\\s*/Page[^s]").findAll(text).count()
        assertEquals(3, pages)
        assertTrue(text.contains("/Outlines"))
        assertEquals(0..2, CompressOptions().pageIndices(pages))
    }

    @Test fun xrefOffsetIsValid() {
        val start = Regex("startxref\\s+(\\d+)").find(text)!!.groupValues[1].toInt()
        assertTrue(text.substring(start).startsWith("xref"))
    }
}
