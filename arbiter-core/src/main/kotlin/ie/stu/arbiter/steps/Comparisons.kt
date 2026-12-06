package ie.stu.arbiter.steps

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationResult
import kotlinx.serialization.Serializable

/**
 * A requirement checked by comparing chapters in steps (decision 1009): Arbiter writes a question for each chapter,
 * the model takes notes on one chapter at a time, decides from the notes alone, and confirms any problem it finds
 * against the passages. The model never reads two chapters in one call.
 *
 * @property key identifies it in a run: `<chapter id>:<path>` for a chapter contract with `see`, `book.<path>` for an
 *   `across` comparison.
 * @property contract the requirement; its category gives the polarity.
 * @property owner the chapter a `see` contract belongs to; null for an `across` comparison.
 * @property scope every chapter whose notes the decision reads, in reading order.
 * @property sources the chapters noted first, whose notes are carried into the other chapters' questions (a
 *   two-round comparison, decision 1010); empty for a one-round comparison.
 */
data class Requirement(
    val key: String,
    val contract: Contract,
    val owner: ChapterRef?,
    val scope: List<ChapterRef>,
    val sources: List<ChapterRef> = emptyList(),
) {
    /** True when the sources are noted first and their notes carried into the other chapters' questions. */
    val twoRounds: Boolean get() = sources.isNotEmpty()

    /** The chapters asked in the first round: the sources, or every chapter in scope. */
    val firstRound: List<ChapterRef> get() = if (twoRounds) sources else scope

    /** The chapters asked in the second round, with the sources' notes: the scope without the sources. */
    val carriedTo: List<ChapterRef> get() = if (twoRounds) scope.filter { c -> sources.none { it.id == c.id } } else emptyList()
}

/**
 * A note: a fact a chapter states, in the model's words, and the passage that shows it. Only notes whose quote was
 * found in the chapter are kept, so [span] is always set (chapter-text coordinates).
 */
@Serializable
data class Note(val fact: String, val quote: String, val span: TextSpan)

/**
 * The notes one chapter gave for one question.
 *
 * @property dropped notes left out because their quote is not in the chapter.
 */
@Serializable
data class NoteSet(val notes: List<Note> = emptyList(), val dropped: Int = 0)

/** The steps of a comparison, for progress. */
enum class Step { NOTES, DECIDE, CONFIRM }

/**
 * Progress through the steps: the [index]th of [total] units of [step] is starting (a chapter's notes, a decision,
 * a confirmation). Units answered from the cache are not reported.
 *
 * @property chapter the chapter being noted; for a decision or confirmation, the requirement's own chapter (null for
 *   an `across` comparison).
 */
data class StepProgress(val step: Step, val chapter: ChapterRef?, val index: Int, val total: Int)

/**
 * The outcome of one requirement.
 *
 * @property result the verdict, with the cited notes' quotes as evidence; quotes from a chapter other than the
 *   owner carry their chapter.
 * @property questions the question each chapter in scope was asked, by chapter id, in reading order.
 * @property notes each written chapter's notes, by chapter id, in reading order.
 * @property cited the notes the decision rests on, by chapter id, in reading order.
 * @property unwritten the chapters in scope with no text yet.
 */
data class StepOutcome(
    val requirement: Requirement,
    val result: VerificationResult,
    val questions: Map<String, String> = emptyMap(),
    val notes: Map<String, NoteSet> = emptyMap(),
    val cited: Map<String, List<Note>> = emptyMap(),
    val unwritten: List<ChapterRef> = emptyList(),
)

/**
 * The fixed splits (decision 1009): the question each chapter is asked, and the question to decide. The author can
 * replace them with `ask` and `decide`. Model-written splits wait for Phase D.
 */
object Split {

    /** The first-round question: the requirement, or the author's `ask`. */
    fun firstQuestion(requirement: Requirement): String {
        val comparison = requirement.contract.comparison
        return comparison?.ask ?: "Note every fact in this chapter that bears on this: ${requirement.contract.description}"
    }

    /**
     * The second-round question for a two-round comparison, carrying [carried] (each source chapter with its notes)
     * so that a chapter that keeps a promise without mentioning it is still noted.
     */
    fun carriedQuestion(requirement: Requirement, carried: List<Pair<ChapterRef, List<Note>>>): String {
        val subject = requirement.contract.comparison?.ask ?: requirement.contract.description
        val withNotes = carried.filter { it.second.isNotEmpty() }
        if (withNotes.isEmpty()) {
            return "Note every fact in this chapter that bears on this: $subject"
        }
        return buildString {
            append("Notes from other chapters:\n")
            for ((ref, notes) in withNotes) {
                for (note in notes) append("- In ").append(ref.displayName).append(": ").append(note.fact).append('\n')
            }
            append(carriedInstruction(subject))
        }
    }

    /** The instruction that follows the carried notes in a second-round question. */
    fun carriedInstruction(subject: String): String =
        "Note every passage in this chapter that keeps, repeats, changes or contradicts those notes, or that bears on " +
            "this: $subject. Include passages that do so without mentioning them directly."

    /** The question to decide: the author's `decide`, or the requirement itself. */
    fun decideQuestion(requirement: Requirement): String =
        requirement.contract.comparison?.decide ?: requirement.contract.description

    /** `2. The Ferry`, how a chapter is named in decisions and messages. */
    fun label(ref: ChapterRef): String = "${ref.order}. ${ref.displayName}"
}
