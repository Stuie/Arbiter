package ie.stu.arbiter.ingest

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds small synthetic `.docx` files for tests: WordprocessingML written by hand, zipped with the parts Word
 * itself writes (content types, package and document relationships, styles, comments, footnotes).
 *
 * Body XML is given as raw `w:p`/`w:tbl` elements; helpers build the common paragraph shapes.
 */
class DocxBuilder {
    private val body = StringBuilder()
    private val comments = StringBuilder()
    private val footnotes = StringBuilder()
    private var nextNote = 1

    /** A paragraph with style [style] (a style id, e.g. `Heading1`) and plain-text runs. */
    fun paragraph(text: String, style: String? = null): DocxBuilder = raw(
        "<w:p>${style?.let { "<w:pPr><w:pStyle w:val=\"$it\"/></w:pPr>" } ?: ""}${run(text)}</w:p>",
    )

    /** A `Heading N` paragraph. */
    fun heading(level: Int, text: String): DocxBuilder = paragraph(text, "Heading$level")

    /** Raw body XML (one or more `w:p`/`w:tbl` elements). */
    fun raw(xml: String): DocxBuilder {
        body.append(xml)
        return this
    }

    /** A comment; returns the run XML that references it, for use inside a paragraph. */
    fun comment(text: String): String {
        val id = nextNote++
        comments.append("<w:comment w:id=\"$id\" w:author=\"A\"><w:p>${run(text)}</w:p></w:comment>")
        return "<w:commentRangeStart w:id=\"$id\"/><w:r><w:commentReference w:id=\"$id\"/></w:r>"
    }

    /** A footnote; returns the run XML that references it. */
    fun footnote(text: String): String {
        val id = nextNote++
        footnotes.append("<w:footnote w:id=\"$id\"><w:p>${run(text)}</w:p></w:footnote>")
        return "<w:r><w:rPr><w:rStyle w:val=\"FootnoteReference\"/></w:rPr><w:footnoteReference w:id=\"$id\"/></w:r>"
    }

    /** Writes the document to [file] and returns it. */
    fun write(file: Path): Path {
        Files.createDirectories(file.toAbsolutePath().parent)
        ZipOutputStream(Files.newOutputStream(file)).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            put("[Content_Types].xml", CONTENT_TYPES)
            put("_rels/.rels", PACKAGE_RELS)
            put("word/_rels/document.xml.rels", DOCUMENT_RELS)
            put("word/document.xml", "$XML_DECL<w:document $NS><w:body>$body<w:sectPr/></w:body></w:document>")
            put("word/styles.xml", STYLES)
            put("word/comments.xml", "$XML_DECL<w:comments $NS>$comments</w:comments>")
            put(
                "word/footnotes.xml",
                "$XML_DECL<w:footnotes $NS><w:footnote w:type=\"separator\" w:id=\"-1\"><w:p><w:r><w:separator/></w:r></w:p></w:footnote>" +
                    "<w:footnote w:type=\"continuationSeparator\" w:id=\"0\"><w:p><w:r><w:continuationSeparator/></w:r></w:p></w:footnote>" +
                    "$footnotes</w:footnotes>",
            )
        }
        return file
    }

    companion object {
        const val XML_DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        const val NS = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" " +
            "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""

        /** One run of plain text (spaces preserved). */
        fun run(text: String): String = "<w:r><w:t xml:space=\"preserve\">${escape(text)}</w:t></w:r>"

        fun escape(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

        private const val CONTENT_TYPES = XML_DECL +
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
            "</Types>"

        private const val PACKAGE_RELS = XML_DECL +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
            "</Relationships>"

        private const val DOCUMENT_RELS = XML_DECL +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
            "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/comments\" Target=\"comments.xml\"/>" +
            "<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/footnotes\" Target=\"footnotes.xml\"/>" +
            "<Relationship Id=\"rId4\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink\" Target=\"https://example.invalid/\" TargetMode=\"External\"/>" +
            "</Relationships>"

        private const val STYLES = XML_DECL + "<w:styles $NS>" +
            "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>" +
            "<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/></w:style>" +
            "<w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normal\"/>" +
            "<w:pPr><w:outlineLvl w:val=\"0\"/></w:pPr></w:style>" +
            "<w:style w:type=\"paragraph\" w:styleId=\"Heading2\"><w:name w:val=\"heading 2\"/><w:basedOn w:val=\"Normal\"/>" +
            "<w:pPr><w:outlineLvl w:val=\"1\"/></w:pPr></w:style>" +
            "<w:style w:type=\"paragraph\" w:styleId=\"Heading3\"><w:name w:val=\"heading 3\"/><w:basedOn w:val=\"Normal\"/></w:style>" +
            "<w:style w:type=\"paragraph\" w:customStyle=\"1\" w:styleId=\"ChapterTitle\"><w:name w:val=\"Chapter Title\"/>" +
            "<w:basedOn w:val=\"Heading1\"/></w:style>" +
            "<w:style w:type=\"paragraph\" w:customStyle=\"1\" w:styleId=\"Kapitel\"><w:name w:val=\"Überschrift 1\"/>" +
            "<w:pPr><w:outlineLvl w:val=\"0\"/></w:pPr></w:style>" +
            "</w:styles>"
    }
}
