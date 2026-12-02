package ie.stu.arbiter.verifier

import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.model.TextSpan

/**
 * The part of a chapter a contract is judged on: the whole text, or one section's slice of it.
 *
 * @property text the scoped text (a substring of `ManuscriptChapter.text`).
 * @property offset where [text] starts in the chapter text.
 * @property sectionId the section id for section-scoped contracts, null for the whole chapter.
 */
data class ScopedText(val text: String, val offset: Int, val sectionId: String?) {

    /** Maps a span of [text] to chapter-text coordinates. */
    fun toChapter(span: TextSpan): TextSpan = TextSpan(span.start + offset, span.end + offset)

    /** "the text" or "section 'id'", for notes shown to the author. */
    val label: String get() = if (sectionId == null) "the text" else "section '$sectionId'"

    companion object {
        /** The whole of [chapter]. */
        fun whole(chapter: ManuscriptChapter): ScopedText = ScopedText(chapter.text, 0, null)

        /** The text [contract] is judged on, or null when its scope names a section [chapter] does not have. */
        fun of(chapter: ManuscriptChapter, contract: Contract): ScopedText? = when (val scope = contract.scope) {
            is ContractScope.Chapter -> whole(chapter)
            is ContractScope.Section -> chapter.section(scope.sectionId)?.let {
                ScopedText(it.span.substringOf(chapter.text), it.span.start, it.id)
            }
        }
    }
}
