package ie.stu.arbiter.ingest.neo

import ie.stu.arbiter.ingest.NoteKind
import ie.stu.arbiter.ingest.pipeline.Block
import ie.stu.arbiter.ingest.pipeline.BlockKind
import ie.stu.arbiter.ingest.pipeline.ExtractedChapter
import ie.stu.arbiter.ingest.pipeline.HtmlBlockExtractor
import ie.stu.arbiter.ingest.pipeline.IngestPipeline
import ie.stu.arbiter.ingest.pipeline.NoteAnchors
import ie.stu.arbiter.ingest.pipeline.PendingNote
import ie.stu.arbiter.ingest.pipeline.SectionDecl
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Reads one Neo chapter file (a bare sequence of `<p>` elements) into blocks, sections and notes, following
 * Neo's own model (decision 0200, confirmed against Neo's `cards.js`, `tabs.js`, `export.js`, `core.js`,
 * `footnotes.js`):
 *
 * - **Sections**: the chapter is cut at its scene breaks (`p.scene-break`); each piece is a section, which takes
 *   the first `data-sec-id` in it that names one of the chapter's section notes and is not claimed by an earlier
 *   piece (falling back to the break's `data-sec-brk`). The scene break belongs to the section after it.
 * - **Ghosts**: `.ghost` paragraphs are outline-card notes shown on the page for unwritten sections. They are
 *   always removed (whatever the preset), together with the scene break Neo planted for them
 *   (`p.scene-break[data-sec-brk=<ghost's data-sec-id>]`), as Neo's own export does. Their section stays, empty.
 * - **Placeholders**: `span.ph-mark[data-sid]` flags become [NoteKind.PLACEHOLDER] notes whose text is the
 *   sticky note with that id in `stickies.json`, anchored where the flag sat.
 * - **Footnotes**: `span.fn[data-note]` markers become [NoteKind.COMMENT] notes `Footnote: …`, anchored.
 * - `.darling-anchor` spans (old Neo) are removed.
 * - Then the pipeline's element rules run, and blocks are extracted (`p.litrpg` boxes keep their spaces).
 */
internal object NeoChapterReader {

    private val extractor = HtmlBlockExtractor(
        sceneBreakSelector = "p.scene-break, .scene-break",
        preformattedSelector = "pre, p.litrpg",
    )

    private class Piece(val sceneBreak: Element?) {
        val items = ArrayList<Node>()
        var id: String? = null
    }

    /**
     * @param html the chapter file's content ("" for a missing file).
     * @param sectionNoteIds ids of the chapter's section notes (`sectionNotes[chId][*].id`).
     * @param stickies sticky-note text by sticky id.
     * @param notes notes collected so far (outline cards); placeholder and footnote notes are appended.
     */
    fun read(
        html: String,
        sectionNoteIds: Set<String>,
        stickies: Map<String, String>,
        pipeline: IngestPipeline,
        notes: MutableList<PendingNote>,
    ): ExtractedChapter {
        val body = Jsoup.parseBodyFragment(html).body()
        val canAnchor = NoteAnchors.canAnchor(html)

        // 1. Cut into pieces at the top-level scene breaks.
        val pieces = arrayListOf(Piece(null))
        for (node in body.childNodes().toList()) {
            if (node is Element && node.hasClass("scene-break")) pieces += Piece(node)
            else if (node is Element || (node is TextNode && !node.isBlank)) pieces.last().items += node
        }

        // 2. Each piece claims the first unclaimed section-note id it carries.
        val claimed = HashSet<String>()
        for (piece in pieces) {
            val id = piece.items.asSequence().filterIsInstance<Element>().map { it.attr("data-sec-id") }
                .firstOrNull { it in sectionNoteIds && it !in claimed }
                ?: piece.sceneBreak?.attr("data-sec-brk")?.takeIf { it in sectionNoteIds && it !in claimed }
            if (id != null) {
                piece.id = id
                claimed += id
            }
        }

        // 3. Ghosts go, with the scene break planted for each.
        val ghosts = body.select(".ghost")
        for (ghost in ghosts) {
            val secId = ghost.attr("data-sec-id")
            if (secId.isNotEmpty()) {
                body.select("p.scene-break").firstOrNull { it.attr("data-sec-brk") == secId }?.remove()
            }
        }
        ghosts.remove()

        // 4. Placeholder flags and footnote markers become anchored notes; old darling anchors go.
        for (mark in body.select(".ph-mark")) {
            replaceWithNote(mark, PendingNote(NoteKind.PLACEHOLDER, stickies[mark.attr("data-sid")].orEmpty().trim()), canAnchor, notes)
        }
        for (fn in body.select(".fn")) {
            val text = fn.attr("data-note").trim()
            if (text.isEmpty()) fn.remove()
            else replaceWithNote(fn, PendingNote(NoteKind.COMMENT, "Footnote: $text"), canAnchor, notes)
        }
        body.select(".darling-anchor").remove()

        // 5. Configured element rules (the neo preset's are a backstop for the steps above).
        pipeline.applyElementRules(body)

        // 6. Blocks, piece by piece.
        val blocks = ArrayList<Block>()
        pieces.forEachIndexed { index, piece ->
            if (piece.sceneBreak != null && piece.sceneBreak.parent() != null) blocks += Block.sceneBreak(index)
            for (item in piece.items) {
                if (item.parentNode() == null) continue
                when (item) {
                    is Element -> extractor.extractElement(item, index, blocks)
                    is TextNode -> {
                        val text = extractor.looseText(listOf(item))
                        if (text.isNotBlank()) blocks += Block(BlockKind.PARAGRAPH, text, section = index)
                    }
                }
            }
        }
        return ExtractedChapter(blocks, pieces.map { SectionDecl(it.id) }, notes.toList())
    }

    private fun replaceWithNote(element: Element, note: PendingNote, canAnchor: Boolean, notes: MutableList<PendingNote>) {
        val index = notes.size
        notes += note
        if (canAnchor && index <= NoteAnchors.MAX_INDEX) element.replaceWith(TextNode(NoteAnchors.anchor(index)))
        else element.remove()
    }
}
