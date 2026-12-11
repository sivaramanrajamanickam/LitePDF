package app.litepdf

import app.litepdf.pdf.CropMath
import app.litepdf.pdf.Margins
import app.litepdf.reader.ReflowText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CropAndReflowTest {

    @Test fun findsContentBox() {
        val w = 100; val h = 100
        val luma = IntArray(w * h) { 255 }
        for (y in 20 until 80) for (x in 10 until 90) luma[y * w + x] = 0
        val m = CropMath.contentMargins(luma, w, h, padding = 0f)
        assertNotNull(m)
        assertEquals(0.10f, m!!.l, 0.011f); assertEquals(0.20f, m.t, 0.011f)
        assertEquals(0.10f, m.r, 0.011f); assertEquals(0.20f, m.b, 0.011f)
    }

    @Test fun blankPageHasNoBox() {
        assertNull(CropMath.contentMargins(IntArray(400) { 255 }, 20, 20))
    }

    @Test fun documentCropKeepsAllContent() {
        val m = CropMath.documentMargins(listOf(Margins(0.1f, 0.2f, 0.1f, 0.2f), Margins(0.05f, 0.25f, 0.15f, 0.1f), null))
        assertEquals(Margins(0.05f, 0.2f, 0.1f, 0.1f), m)
    }

    @Test fun reflowJoinsLinesAndHyphens() {
        val text = "This is a long line of text that keeps go-\ning on and on until the end of the\nsentence is here.\nShort one.\nNew paragraph starts here and it is quite long as well.\n17"
        val p = ReflowText.paragraphs(text)
        assertTrue(p.first().text.contains("going on and on"))
        assertTrue(p.none { it.text == "17" })
    }

    @Test fun reflowSplitsAtBlankLines() {
        val p = ReflowText.paragraphs("First paragraph line one\nline two.\n\nSecond paragraph.")
        assertEquals(2, p.size)
        assertEquals("First paragraph line one line two.", p[0].text)
    }

    @Test fun detectsHeadings() {
        val p = ReflowText.paragraphs("CHAPTER ONE\n\nIt was a bright cold day in April.")
        assertTrue(p[0].heading)
    }

    @Test fun sentenceSplitting() {
        val t = "Dr. Smith arrived. He said hello! Was it late? Yes."
        val s = ReflowText.sentences(t).map { t.substring(it.first, it.last + 1) }
        assertEquals(listOf("Dr. Smith arrived.", "He said hello!", "Was it late?", "Yes."), s)
    }

    @Test fun wordAtPosition() {
        val t = "hello wonderful world"
        val r = ReflowText.wordAt(t, 8)!!
        assertEquals("wonderful", t.substring(r.first, r.last + 1))
    }
}
