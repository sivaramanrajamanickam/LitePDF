package app.litepdf.epub

import app.litepdf.reader.ReflowText
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.File
import java.net.URLDecoder
import java.util.zip.ZipFile

/**
 * Minimal EPUB 2/3 reader: reads the spine in order and turns each chapter into plain
 * paragraphs for LitePDF's reflow reader. Images, CSS and fixed layouts are not rendered.
 */
class EpubBook private constructor(
    val title: String,
    val author: String,
    val chapters: List<Chapter>,
) {
    data class Chapter(val title: String, val paragraphs: List<ReflowText.Paragraph>)

    companion object {
        fun open(file: File): EpubBook = ZipFile(file).use { zip ->
            fun read(path: String): String? = zip.getEntry(path)?.let { e -> zip.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) } }

            val container = read("META-INF/container.xml") ?: error("Not an EPUB file (no container.xml)")
            val opfPath = Jsoup.parse(container, "", Parser.xmlParser()).selectFirst("rootfile")?.attr("full-path")
                ?: error("EPUB has no package file")
            val opfDir = opfPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
            val opf = Jsoup.parse(read(opfPath) ?: error("Missing $opfPath"), "", Parser.xmlParser())

            val title = opf.selectFirst("metadata > *|title, metadata title")?.text()?.trim().orEmpty()
            val author = opf.selectFirst("metadata > *|creator, metadata creator")?.text()?.trim().orEmpty()

            data class Item(val href: String, val type: String, val props: String)
            val manifest = HashMap<String, Item>()
            for (it in opf.select("manifest > item")) {
                manifest[it.attr("id")] = Item(resolve(opfDir, it.attr("href")), it.attr("media-type"), it.attr("properties"))
            }

            // Chapter titles from the EPUB3 nav document or the EPUB2 NCX.
            val titles = HashMap<String, String>()
            manifest.values.firstOrNull { "nav" in it.props.split(' ') }?.let { nav ->
                read(nav.href)?.let { html ->
                    val navDir = nav.href.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                    Jsoup.parse(html).select("nav a[href]").forEach { a ->
                        titles.putIfAbsent(resolve(navDir, a.attr("href").substringBefore('#')), a.text().trim())
                    }
                }
            }
            if (titles.isEmpty()) {
                val ncxId = opf.selectFirst("spine")?.attr("toc")
                val ncx = manifest[ncxId] ?: manifest.values.firstOrNull { it.type == "application/x-dtbncx+xml" }
                ncx?.let { n ->
                    read(n.href)?.let { xml ->
                        val ncxDir = n.href.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                        Jsoup.parse(xml, "", Parser.xmlParser()).select("navPoint").forEach { np ->
                            val label = np.selectFirst("navLabel text")?.text()?.trim().orEmpty()
                            val src = np.selectFirst("content")?.attr("src")?.substringBefore('#').orEmpty()
                            if (src.isNotEmpty() && label.isNotEmpty()) titles.putIfAbsent(resolve(ncxDir, src), label)
                        }
                    }
                }
            }

            val chapters = ArrayList<Chapter>()
            for (ref in opf.select("spine > itemref")) {
                val item = manifest[ref.attr("idref")] ?: continue
                if (!item.type.contains("html")) continue
                val html = read(item.href) ?: continue
                val doc = Jsoup.parse(html)
                val paras = paragraphs(doc)
                if (paras.isEmpty()) continue
                val t = titles[item.href] ?: doc.selectFirst("h1, h2, h3")?.text()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: doc.title().trim().ifEmpty { "Section ${chapters.size + 1}" }
                chapters += Chapter(t, paras)
            }
            if (chapters.isEmpty()) error("This EPUB has no readable text")
            EpubBook(title.ifEmpty { file.nameWithoutExtension }, author, chapters)
        }

        private fun paragraphs(doc: Document): List<ReflowText.Paragraph> {
            val body = doc.body() ?: return emptyList()
            val blocks = body.select("h1, h2, h3, h4, h5, h6, p, li, blockquote, pre, dt, dd, figcaption")
                .filter { el -> el.parents().none { it.tagName() in setOf("p", "li", "blockquote") } }
            val out = ArrayList<ReflowText.Paragraph>()
            if (blocks.isEmpty()) {
                body.wholeText().split(Regex("\\n\\s*\\n")).map { it.replace(Regex("\\s+"), " ").trim() }
                    .filter { it.isNotEmpty() }.forEach { out += ReflowText.Paragraph(it) }
                return out
            }
            for (el: Element in blocks) {
                val t = el.text().trim()
                if (t.isNotEmpty()) out += ReflowText.Paragraph(t, heading = el.tagName().matches(Regex("h[1-6]")))
            }
            return out
        }

        private fun resolve(dir: String, href: String): String {
            val decoded = runCatching { URLDecoder.decode(href, "UTF-8") }.getOrDefault(href)
            val parts = ArrayList<String>()
            for (p in (dir + decoded).split('/')) {
                when (p) { "", "." -> {}; ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1); else -> parts += p }
            }
            return parts.joinToString("/")
        }
    }
}
