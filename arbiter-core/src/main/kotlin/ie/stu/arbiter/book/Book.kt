package ie.stu.arbiter.book

import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationSummary
import java.text.NumberFormat
import java.util.Locale

/**
 * A count with an optional minimum and maximum, both inclusive (decision 1004). `80000..95000`, `..6000`,
 * `2000..`, `22` (exactly).
 *
 * The maximum is a **limit**: going over it fails a run whenever it is checked. The minimum is a **target**:
 * while drafting it is shown as progress and never fails a run; `verify --final` makes it a requirement.
 */
data class CountRange(val min: Int? = null, val max: Int? = null) {
    init {
        require(min != null || max != null) { "A count range needs a minimum or a maximum" }
        require(min == null || min >= 0) { "A minimum cannot be negative" }
        require(min == null || max == null || min <= max) { "The minimum ($min) is above the maximum ($max)" }
    }

    /** True when [value] is at or above the minimum (or there is none). */
    fun meetsMin(value: Int): Boolean = min == null || value >= min

    /** True when [value] is at or below the maximum (or there is none). */
    fun withinMax(value: Int): Boolean = max == null || value <= max

    /** `80,000 to 95,000`, `at most 6,000`, `at least 2,000`, `exactly 22`. */
    fun describe(): String = when {
        min != null && max != null && min == max -> "exactly ${format(min)}"
        min != null && max != null -> "${format(min)} to ${format(max)}"
        max != null -> "at most ${format(max)}"
        else -> "at least ${format(min!!)}"
    }

    /** For progress lines: `80,000–95,000`, `at most 6,000`, `at least 2,000`, `22`. */
    fun compact(): String = when {
        min != null && max != null && min == max -> format(min)
        min != null && max != null -> "${format(min)}–${format(max)}"
        max != null -> "at most ${format(max)}"
        else -> "at least ${format(min!!)}"
    }

    override fun toString(): String = "${min ?: ""}..${max ?: ""}"

    companion object {
        /** `12,345`. */
        fun format(n: Int): String = NumberFormat.getIntegerInstance(Locale.ENGLISH).format(n)
    }
}

/** What a [BookTarget] counts. */
enum class TargetKind(val key: String, val label: String) {
    /** Words in the whole book. */
    WORDS("words", "Words"),

    /** Chapters of kind chapter (prologues, epilogues and other kinds are counted apart). */
    CHAPTERS("chapters", "Chapters"),

    /** Words in each chapter. */
    CHAPTER_WORDS("chapter_words", "Chapter words"),

    /** Uses of a word or phrase in the whole book. */
    PHRASE("phrases", "Phrase"),
}

/**
 * A count the book file sets under `targets` (decision 1004). Arbiter counts; the model is never asked.
 *
 * @property kind what is counted.
 * @property range the allowed count.
 * @property phrase the word or phrase, for [TargetKind.PHRASE].
 * @property origin where the target was written.
 */
data class BookTarget(
    val kind: TargetKind,
    val range: CountRange,
    val phrase: String? = null,
    val origin: ContractOrigin? = null,
) {
    init {
        require((kind == TargetKind.PHRASE) == (phrase != null)) { "A phrase target needs its phrase, and only it" }
    }

    /** `targets.words`, `targets.phrases.suddenly`. */
    val path: String
        get() = if (kind == TargetKind.PHRASE) "targets.phrases.${slug(phrase!!)}" else "targets.${kind.key}"

    /** `Words: 80,000 to 95,000`, `"suddenly": at most 10`. */
    val description: String
        get() = if (kind == TargetKind.PHRASE) "\"$phrase\": ${range.describe()}" else "${kind.label}: ${range.describe()}"

    private fun slug(text: String): String =
        text.trim().lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "_").trim('_').ifEmpty { "_" }
}

/**
 * Where a book contract applies and how its chapters' answers combine (decision 1003).
 *
 * Every placement has a [selection]: the chapters it concerns.
 */
sealed interface Placement {
    /** The chapters this placement concerns. */
    val selection: ChapterSelection

    /** `in 2 and 4`, `somewhere in 10 to 14`, `first in The Reckoning`, `every 3 chapters in act 2`. */
    fun describe(): String

    /** Each selected chapter must pass: the combined result is the worst part. */
    data class Each(override val selection: ChapterSelection) : Placement {
        override fun describe(): String = when {
            selection.isAll -> "every chapter"
            BEFORE_AFTER.containsMatchIn(selection.text) -> selection.text
            else -> "in ${selection.text}"
        }
    }

    /** At least one selected chapter must pass: the best part, naming which chapter. */
    data class Somewhere(override val selection: ChapterSelection) : Placement {
        override fun describe(): String = if (selection.isAll) "somewhere in the book" else "somewhere in ${selection.text}"
    }

    /** It happens in this one chapter and in no earlier chapter (a reveal). */
    data class FirstIn(override val selection: ChapterSelection) : Placement {
        override fun describe(): String = "first in ${selection.text}"
    }

    /** At least [count] selected chapters pass. */
    data class AtLeast(val count: Int, override val selection: ChapterSelection) : Placement {
        override fun describe(): String =
            "in at least ${chapters(count)}" + if (selection.isAll) "" else " of ${selection.text}"
    }

    /** It happens in at least one and at most [count] selected chapters. */
    data class AtMost(val count: Int, override val selection: ChapterSelection) : Placement {
        override fun describe(): String =
            "in at most ${chapters(count)}" + if (selection.isAll) "" else " of ${selection.text}"
    }

    /** No run of [count] written chapters among the selection goes without it. */
    data class Every(val count: Int, override val selection: ChapterSelection) : Placement {
        override fun describe(): String =
            "every ${chapters(count)}" + if (selection.isAll) "" else " in ${selection.text}"
    }

    companion object {
        private val BEFORE_AFTER = Regex("^(before|after)\\s", RegexOption.IGNORE_CASE)

        /** Every chapter. */
        val EVERYWHERE: Placement = Each(ChapterSelection.ALL)

        private fun chapters(n: Int): String = if (n == 1) "1 chapter" else "$n chapters"
    }
}

/**
 * A contract from a book file: an ordinary [contract] (path, description, category, origin) and its [placement].
 */
data class BookContract(val contract: Contract, val placement: Placement)

/**
 * A named chapter selection from a book file's groups (`act 2: 9 to 18`).
 *
 * @property name the name as written.
 * @property selection the chapters it holds; it may name other groups.
 * @property origin where it was written.
 */
data class BookGroup(val name: String, val selection: ChapterSelection, val origin: ContractOrigin? = null)

/**
 * Everything the book files in `contracts/` declare (decision 1001), merged in file-name order.
 *
 * @property contracts book contracts with their placements; paths are unique.
 * @property targets counts to check.
 * @property groups named chapter selections (`act 2`), in file order; the first of a name wins.
 * @property continuity whether each chapter's `state_after` contracts are carried into the next chapter.
 * @property warnings problems found while reading the files.
 * @property sources the book files, as display paths.
 */
data class BookContractSet(
    val contracts: List<BookContract> = emptyList(),
    val targets: List<BookTarget> = emptyList(),
    val groups: List<BookGroup> = emptyList(),
    val continuity: Boolean = false,
    val warnings: List<ContractWarning> = emptyList(),
    val sources: List<String> = emptyList(),
) {
    /** True when there are no book files. */
    val isEmpty: Boolean get() = sources.isEmpty()

    /** The groups by name, for [ChapterSelection.resolve]. */
    val groupMap: Map<String, ChapterSelection> get() = groups.associate { it.name to it.selection }

    /** The target of [kind] (for phrases, the first), or null. */
    fun target(kind: TargetKind): BookTarget? = targets.firstOrNull { it.kind == kind }

    companion object {
        /** No book files. */
        val EMPTY: BookContractSet = BookContractSet()
    }
}

/**
 * One chapter's share of a [BookResult]: its verdict for a placed contract, or its count for a target.
 *
 * @property chapter the chapter.
 * @property status how the chapter did.
 * @property note a short explanation (`7,450 words`).
 * @property result the chapter's verification result, for placed contracts.
 */
data class BookPart(
    val chapter: ChapterRef,
    val status: VerificationStatus,
    val note: String? = null,
    val result: VerificationResult? = null,
)

/**
 * The result of one book requirement: a target, a finishing check or a placed contract.
 *
 * @property path `targets.words`, `final.placeholders`, `must_occur[0]`.
 * @property description what is required, for the author.
 * @property status the combined verdict.
 * @property note why, in a few words (`96,200 words`, `found in 2 but not in 4`).
 * @property placement where it applies (`in 2 and 4`), for placed contracts.
 * @property parts the chapters' shares, in reading order. A part's status is its share in the outcome: for
 *   `in at most 1 chapter`, a chapter where it happens is VIOLATED when there are too many.
 * @property origin where it was written.
 * @property category the category of a placed contract or of continuity; null for targets and finishing checks.
 */
data class BookResult(
    val path: String,
    val description: String,
    val status: VerificationStatus,
    val note: String? = null,
    val placement: String? = null,
    val parts: List<BookPart> = emptyList(),
    val origin: ContractOrigin? = null,
    val category: ContractCategory? = null,
)

/**
 * Counts that show how far the draft has come (decision 1004). Never a failure while drafting.
 *
 * @property words words in the whole book (the text Arbiter checks: placeholders and ghost text removed).
 * @property wordsTarget the `words` target, if any.
 * @property chapters chapters of kind chapter.
 * @property chaptersTarget the `chapters` target, if any.
 * @property prologues prologues.
 * @property epilogues epilogues.
 * @property others chapters of other kinds.
 * @property placeholders placeholder marks left in the prose.
 * @property unwritten chapters with no text yet.
 * @property short written chapters under the `chapter_words` minimum.
 * @property chapterWordsTarget the `chapter_words` target, if any.
 */
data class BookProgress(
    val words: Int,
    val wordsTarget: CountRange? = null,
    val chapters: Int,
    val chaptersTarget: CountRange? = null,
    val prologues: Int = 0,
    val epilogues: Int = 0,
    val others: Int = 0,
    val placeholders: Int = 0,
    val unwritten: List<ChapterRef> = emptyList(),
    val short: List<ChapterRef> = emptyList(),
    val chapterWordsTarget: CountRange? = null,
)

/**
 * The book section of a run (decision 1000).
 *
 * @property results one per target, finishing check (with `--final`) and book contract.
 * @property progress the draft's progress.
 * @property final whether minimums and finishing checks were requirements (`verify --final`).
 * @property warnings book-file problems worth showing with the results (unknown chapters, unread files).
 * @property sources the book files.
 */
data class BookReport(
    val results: List<BookResult>,
    val progress: BookProgress,
    val final: Boolean = false,
    val warnings: List<String> = emptyList(),
    val sources: List<String> = emptyList(),
) {
    /** Counts by status over [results]. */
    val summary: VerificationSummary
        get() = VerificationSummary(
            total = results.size,
            satisfied = results.count { it.status == VerificationStatus.SATISFIED },
            partial = results.count { it.status == VerificationStatus.PARTIAL },
            notFound = results.count { it.status == VerificationStatus.NOT_FOUND },
            violated = results.count { it.status == VerificationStatus.VIOLATED },
            errors = results.count { it.status == VerificationStatus.ERROR },
            skipped = results.count { it.status == VerificationStatus.SKIPPED },
        )
}
