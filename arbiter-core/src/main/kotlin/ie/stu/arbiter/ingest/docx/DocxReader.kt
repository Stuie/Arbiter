package ie.stu.arbiter.ingest.docx

import ie.stu.arbiter.FileReadException
import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.NoteKind
import ie.stu.arbiter.ingest.pipeline.PendingNote
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlin.io.path.isRegularFile

/**
 * A Word document converted to HTML-like elements (decision 0206).
 *
 * @property body a `body` element whose children are one `p` or `h1`–`h6` per Word paragraph, in order.
 *   Headings carry `data-level` (1–9); every element carries the paragraph style id as `data-style` and as a
 *   class. Tracked deletions are `del` elements, hidden text is `span.hidden`, line breaks are `br`, and comment,
 *   footnote and endnote references are empty `x-note` elements whose `data-n` indexes [notes].
 * @property notes comments, footnotes and endnotes referenced from the body.
 * @property canAnchor false when the document already contains characters from the note-anchor plane.
 */
internal class DocxContent(val body: Element, val notes: List<PendingNote>, val canAnchor: Boolean)

/**
 * Reads `.docx` files with `java.util.zip` and jsoup's XML parser (no Apache POI; decision 0013).
 *
 * - The main document part is found through the package relationships (falling back to `word/document.xml`);
 *   styles, comments, footnotes and endnotes through the document's relationships.
 * - Body paragraphs and the paragraphs inside tables and block-level content controls are read in order; text
 *   boxes and drawings are not.
 * - Heading levels come from the paragraph's outline level, else its style (outline level, the built-in name
 *   `heading N`, or a `HeadingN` id, following `basedOn`). The `Title` style is not a heading.
 * - Run text (`w:t`, `w:delText`), tabs (collapsed to a space like other whitespace when blocks are extracted), breaks
 *   and non-breaking/soft hyphens are kept; field codes are not.
 *   Insertions (`w:ins`, `w:moveTo`) are plain text; deletions (`w:del`, `w:moveFrom`) become `del` elements for
 *   the `docx` preset to drop.
 */
internal object DocxReader {

    private const val MAX_PART_BYTES: Int = 64 * 1024 * 1024
    private const val NOTE_TAG = "x-note"
    private val HEADING_NAME = Regex("""heading\s*([1-9])""", RegexOption.IGNORE_CASE)
    private val HEADING_ID = Regex("""heading([1-9])""", RegexOption.IGNORE_CASE)

    private class Style(val name: String?, val basedOn: String?, val outline: Int?)

    /**
     * Reads [file].
     *
     * @throws FileReadException if the file is missing or cannot be read.
     * @throws SourceException if it is not a Word document.
     */
    fun read(file: Path): DocxContent {
        if (!file.isRegularFile()) throw FileReadException(file.toString(), NoSuchFileException(file.toString()))
        try {
            ZipFile(file.toFile()).use { zip ->
                val documentPath = mainDocumentPath(zip)
                val documentBytes = part(zip, documentPath)
                    ?: throw SourceException("$file is not a Word document (no $documentPath)")
                val rels = relationships(zip, documentPath)
                val styles = rels["styles"]?.let { part(zip, it) }?.let { parseStyles(xml(it)) } ?: emptyMap()
                val comments = rels["comments"]?.let { part(zip, it) }?.let { noteTexts(xml(it), "w:comment") } ?: emptyMap()
                val footnotes = rels["footnotes"]?.let { part(zip, it) }?.let { noteTexts(xml(it), "w:footnote") } ?: emptyMap()
                val endnotes = rels["endnotes"]?.let { part(zip, it) }?.let { noteTexts(xml(it), "w:endnote") } ?: emptyMap()
                val raw = String(documentBytes, Charsets.UTF_8)
                val converter = Converter(styles, comments, footnotes, endnotes)
                val document = xml(documentBytes)
                val wBody = document.selectFirst("w|body") ?: throw SourceException("$file has no document body")
                converter.blocks(wBody)
                val canAnchor = raw.codePoints().noneMatch { it in 0xF0000..0xFFFFF }
                return DocxContent(converter.body, converter.notes, canAnchor)
            }
        } catch (e: ZipException) {
            throw SourceException("$file is not a valid .docx file", e)
        } catch (e: IOException) {
            throw FileReadException(file.toString(), e)
        }
    }

    private fun xml(bytes: ByteArray): Document = Jsoup.parse(ByteArrayInputStream(bytes), null, "", Parser.xmlParser())

    private fun part(zip: ZipFile, name: String): ByteArray? {
        val entry = zip.getEntry(name) ?: return null
        if (entry.size > MAX_PART_BYTES) throw SourceException("${zip.name}: part $name is too large")
        zip.getInputStream(entry).use { input ->
            val bytes = input.readNBytes(MAX_PART_BYTES + 1)
            if (bytes.size > MAX_PART_BYTES) throw SourceException("${zip.name}: part $name is too large")
            return bytes
        }
    }

    private fun mainDocumentPath(zip: ZipFile): String {
        val rels = part(zip, "_rels/.rels") ?: return "word/document.xml"
        val target = xml(rels).select("Relationship")
            .firstOrNull { it.attr("Type").endsWith("/officeDocument") }
            ?.attr("Target") ?: return "word/document.xml"
        return resolveTarget("", target)
    }

    /** Relationship targets of [documentPath] by type suffix (`styles`, `comments`, `footnotes`, `endnotes`). */
    private fun relationships(zip: ZipFile, documentPath: String): Map<String, String> {
        val dir = documentPath.substringBeforeLast('/', "")
        val name = documentPath.substringAfterLast('/')
        val relsPath = (if (dir.isEmpty()) "" else "$dir/") + "_rels/$name.rels"
        val result = HashMap<String, String>()
        val bytes = part(zip, relsPath)
        if (bytes != null) {
            for (rel in xml(bytes).select("Relationship")) {
                if (rel.attr("TargetMode").equals("External", ignoreCase = true)) continue
                val type = rel.attr("Type").substringAfterLast('/')
                result.putIfAbsent(type, resolveTarget(dir, rel.attr("Target")))
            }
        }
        for ((type, default) in listOf("styles" to "styles.xml", "comments" to "comments.xml", "footnotes" to "footnotes.xml", "endnotes" to "endnotes.xml")) {
            result.putIfAbsent(type, (if (dir.isEmpty()) "" else "$dir/") + default)
        }
        return result
    }

    private fun resolveTarget(baseDir: String, target: String): String {
        if (target.startsWith("/")) return target.removePrefix("/")
        val parts = ArrayList<String>()
        if (baseDir.isNotEmpty()) parts += baseDir.split('/')
        for (segment in target.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += segment
            }
        }
        return parts.joinToString("/")
    }

    private fun parseStyles(doc: Document): Map<String, Style> = doc.select("w|style").associate { s ->
        val pPr = s.child("w:pPr")
        s.attr("w:styleId") to Style(
            name = s.child("w:name")?.attr("w:val"),
            basedOn = s.child("w:basedOn")?.attr("w:val"),
            outline = pPr?.child("w:outlineLvl")?.attr("w:val")?.toIntOrNull(),
        )
    }

    private fun noteTexts(doc: Document, tag: String): Map<String, String> =
        doc.select(tag.replace(':', '|')).filter {
            it.attr("w:type").isEmpty() || it.attr("w:type") == "normal"
        }.associate { note ->
            note.attr("w:id") to note.select("w|p").joinToString("\n") { p -> plainText(p) }.trim()
        }

    private fun plainText(p: Element): String = buildString {
        for (el in p.select("w|t, w|tab, w|br, w|cr")) {
            when (el.tagName()) {
                "w:t" -> append(el.wholeText())
                "w:tab" -> append('\t')
                else -> append('\n')
            }
        }
    }

    private fun Element.child(tag: String): Element? = children().firstOrNull { it.tagName() == tag }

    private class Converter(
        private val styles: Map<String, Style>,
        private val comments: Map<String, String>,
        private val footnotes: Map<String, String>,
        private val endnotes: Map<String, String>,
    ) {
        val body: Element = Document.createShell("").body()
        val notes = ArrayList<PendingNote>()

        fun blocks(container: Element) {
            for (child in container.children()) {
                when (child.tagName()) {
                    "w:p" -> paragraph(child)
                    "w:tbl" -> child.children().filter { it.tagName() == "w:tr" }.forEach { tr ->
                        tr.children().filter { it.tagName() == "w:tc" }.forEach { blocks(it) }
                    }
                    "w:sdt" -> child.child("w:sdtContent")?.let { blocks(it) }
                    "w:customXml", "w:sdtContent" -> blocks(child)
                }
            }
        }

        private fun paragraph(p: Element) {
            val styleId = p.child("w:pPr")?.child("w:pStyle")?.attr("w:val")?.takeIf { it.isNotEmpty() }
            val level = headingLevel(p, styleId)
            val el = if (level != null) body.appendElement("h${minOf(level, 6)}").attr("data-level", level.toString())
            else body.appendElement("p")
            if (styleId != null) {
                el.attr("data-style", styleId)
                if (styleId.matches(Regex("[A-Za-z0-9_-]+"))) el.addClass(styleId)
            }
            inline(p, el)
        }

        private fun inline(source: Element, target: Element) {
            for (child in source.children()) {
                when (child.tagName()) {
                    "w:r" -> run(child, target)
                    "w:ins", "w:moveTo", "w:hyperlink", "w:smartTag", "w:customXml", "w:fldSimple", "w:dir", "w:bdo",
                    "w:sdtContent",
                    -> inline(child, target)
                    "w:sdt" -> child.child("w:sdtContent")?.let { inline(it, target) }
                    "w:del", "w:moveFrom" -> inline(child, target.appendElement("del"))
                }
            }
        }

        private fun run(r: Element, target: Element) {
            val vanish = r.child("w:rPr")?.child("w:vanish")
            val hidden = vanish != null && vanish.attr("w:val").lowercase() !in setOf("0", "false", "off")
            val dest = if (hidden) target.appendElement("span").addClass("hidden") else target
            for (c in r.children()) {
                when (c.tagName()) {
                    "w:t", "w:delText" -> dest.appendText(c.wholeText())
                    "w:tab", "w:ptab" -> dest.appendText("\t")
                    "w:br", "w:cr" -> dest.appendElement("br")
                    "w:noBreakHyphen" -> dest.appendText("‑")
                    "w:softHyphen" -> dest.appendText("\u00AD")
                    "w:commentReference" -> note(dest, comments[c.attr("w:id")], "")
                    "w:footnoteReference" -> note(dest, footnotes[c.attr("w:id")], "Footnote: ")
                    "w:endnoteReference" -> note(dest, endnotes[c.attr("w:id")], "Endnote: ")
                }
            }
        }

        private fun note(target: Element, text: String?, prefix: String) {
            if (text.isNullOrBlank()) return
            notes += PendingNote(NoteKind.COMMENT, prefix + text)
            target.appendElement(NOTE_TAG).attr("data-n", (notes.size - 1).toString())
        }

        /** Heading level 1–9, or null for body text and the Title style. */
        private fun headingLevel(p: Element, styleId: String?): Int? {
            p.child("w:pPr")?.child("w:outlineLvl")?.attr("w:val")?.toIntOrNull()?.let { if (it in 0..8) return it + 1 }
            return styleId?.let { styleLevel(it, 0) }
        }

        private fun styleLevel(id: String, depth: Int): Int? {
            if (depth > 10) return null
            val style = styles[id]
            val name = style?.name
            if (name.equals("title", ignoreCase = true) || (style == null && id.equals("Title", ignoreCase = true))) return null
            style?.outline?.let { if (it in 0..8) return it + 1 }
            name?.let { HEADING_NAME.matchEntire(it.trim()) }?.let { return it.groupValues[1].toInt() }
            HEADING_ID.matchEntire(id)?.let { return it.groupValues[1].toInt() }
            return style?.basedOn?.let { styleLevel(it, depth + 1) }
        }
    }

    /** The tag of the note placeholder elements in [DocxContent.body]. */
    const val NOTE_ELEMENT: String = NOTE_TAG
}
