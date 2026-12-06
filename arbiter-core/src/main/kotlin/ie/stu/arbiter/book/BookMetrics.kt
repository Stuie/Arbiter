package ie.stu.arbiter.book

import ie.stu.arbiter.ingest.ChapterKind
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.text.TypographicNormalizer

/**
 * Counting for book files (decision 1004): words, chapters, placeholders, unwritten chapters and phrases. Arbiter
 * counts; no model is asked. Pure and thread-safe.
 */
object BookMetrics {

    /**
     * What one chapter contributes to the counts.
     *
     * @property chapter the chapter.
     * @property words its words, as [ManuscriptChapter.wordCount] counts them (placeholders and ghost text removed).
     * @property placeholders placeholder marks left in it.
     * @property unwritten true when it has no text yet (decision 0915).
     * @property phrases how often each phrase target's phrase occurs, by phrase as written.
     */
    data class ChapterCounts(
        val chapter: ChapterRef,
        val words: Int,
        val placeholders: Int,
        val unwritten: Boolean,
        val phrases: Map<String, Int> = emptyMap(),
    )

    private val normalizer = TypographicNormalizer()

    /** The counts of [chapter], counting each of [phrases]. */
    fun count(chapter: ManuscriptChapter, phrases: List<String> = emptyList()): ChapterCounts {
        val unwritten = chapter.text.isBlank()
        val counted = if (phrases.isEmpty() || unwritten) {
            phrases.associateWith { 0 }
        } else {
            val text = normalizer.normalize(chapter.text).normalized
            phrases.associateWith { occurrences(text, it) }
        }
        return ChapterCounts(chapter.ref, if (unwritten) 0 else chapter.wordCount, chapter.placeholderCount, unwritten, counted)
    }

    /**
     * How often [phrase] occurs in [normalizedText] (already normalized by [TypographicNormalizer]): whole words
     * only, ignoring case and typography, so `it's` matches `It’s` and `a beat` does not match `a beaten path`.
     */
    internal fun occurrences(normalizedText: String, phrase: String): Int {
        val wanted = normalizer.normalize(phrase).normalized
        if (wanted.isEmpty()) return 0
        val start = if (wanted.first().isLetterOrDigit()) "(?<![\\p{L}\\p{N}])" else ""
        val end = if (wanted.last().isLetterOrDigit()) "(?![\\p{L}\\p{N}])" else ""
        return Regex(start + Regex.escape(wanted) + end).findAll(normalizedText).count()
    }

    /** The phrases of [book]'s phrase targets. */
    fun phrases(book: BookContractSet): List<String> = book.targets.filter { it.kind == TargetKind.PHRASE }.mapNotNull { it.phrase }

    /**
     * The progress of the draft and the results of [book]'s targets over [counts] (every chapter of the book, in
     * reading order). With [final], minimums are requirements and the finishing checks (no placeholders, no
     * unwritten chapters) are added as results (decision 1005).
     */
    fun evaluate(book: BookContractSet, counts: List<ChapterCounts>, final: Boolean): Pair<BookProgress, List<BookResult>> {
        val chapterWords = book.target(TargetKind.CHAPTER_WORDS)
        val shortChapters = chapterWords?.range?.min?.let { min -> counts.filter { !it.unwritten && it.words < min }.map { it.chapter } }.orEmpty()
        val progress = BookProgress(
            words = counts.sumOf { it.words },
            wordsTarget = book.target(TargetKind.WORDS)?.range,
            chapters = counts.count { it.chapter.kind == ChapterKind.CHAPTER },
            chaptersTarget = book.target(TargetKind.CHAPTERS)?.range,
            prologues = counts.count { it.chapter.kind == ChapterKind.PROLOGUE },
            epilogues = counts.count { it.chapter.kind == ChapterKind.EPILOGUE },
            others = counts.count { it.chapter.kind == ChapterKind.OTHER },
            placeholders = counts.sumOf { it.placeholders },
            unwritten = counts.filter { it.unwritten }.map { it.chapter },
            short = shortChapters,
            chapterWordsTarget = chapterWords?.range,
        )
        val results = ArrayList<BookResult>()
        for (target in book.targets) {
            when (target.kind) {
                TargetKind.WORDS -> total(target, progress.words, final, "word")?.let { results += it }
                TargetKind.CHAPTERS -> total(target, progress.chapters, final, "chapter", kinds(progress))?.let { results += it }
                TargetKind.CHAPTER_WORDS -> results += perChapter(target, counts, final)
                TargetKind.PHRASE -> phrase(target, counts, final)?.let { results += it }
            }
        }
        if (final) results += finishing(counts)
        return progress to results
    }

    /**
     * A whole-book count against its target: VIOLATED over the maximum; under the minimum, VIOLATED with [final]
     * and no result otherwise (it is progress); else SATISFIED.
     */
    private fun total(target: BookTarget, value: Int, final: Boolean, noun: String, extra: String = ""): BookResult? {
        val range = target.range
        val counted = count(value, noun) + extra
        val (status, note) = when {
            !range.withinMax(value) -> VerificationStatus.VIOLATED to "$counted, ${CountRange.format(value - range.max!!)} over"
            !range.meetsMin(value) -> if (final) VerificationStatus.VIOLATED to "$counted, ${CountRange.format(range.min!! - value)} short" else return null
            else -> VerificationStatus.SATISFIED to counted
        }
        return BookResult(target.path, target.description, status, note, origin = target.origin)
    }

    private fun kinds(p: BookProgress): String {
        val extras = buildList {
            if (p.prologues > 0) add(if (p.prologues == 1) "a prologue" else "${p.prologues} prologues")
            if (p.epilogues > 0) add(if (p.epilogues == 1) "an epilogue" else "${p.epilogues} epilogues")
            if (p.others > 0) add(count(p.others, "other part"))
        }
        return if (extras.isEmpty()) "" else " plus " + extras.joinToString(" and ")
    }

    /**
     * Each chapter's words against the target: chapters over the maximum fail it; written chapters under the
     * minimum fail it only with [final]. Unwritten chapters are left out (the finishing checks cover them).
     */
    private fun perChapter(target: BookTarget, counts: List<ChapterCounts>, final: Boolean): BookResult {
        val range = target.range
        val written = counts.filter { !it.unwritten }
        val over = written.filter { !range.withinMax(it.words) }
        val under = written.filter { !range.meetsMin(it.words) }
        val failing = over + if (final) under else emptyList()
        val parts = failing.sortedBy { it.chapter.order }.map {
            BookPart(it.chapter, VerificationStatus.VIOLATED, count(it.words, "word"))
        }
        val status = if (failing.isEmpty()) VerificationStatus.SATISFIED else VerificationStatus.VIOLATED
        val note = when {
            written.isEmpty() -> "no chapter written yet"
            failing.isNotEmpty() -> listOfNotNull(
                over.takeIf { it.isNotEmpty() }?.let { "${count(it.size, "chapter")} over ${CountRange.format(range.max!!)}" },
                under.takeIf { final && it.isNotEmpty() }?.let { "${count(it.size, "chapter")} under ${CountRange.format(range.min!!)}" },
            ).joinToString("; ")
            under.isNotEmpty() -> "${count(written.size, "written chapter")}; ${under.size} under ${CountRange.format(range.min!!)} so far"
            else -> "${count(written.size, "written chapter")}, longest ${CountRange.format(written.maxOf { it.words })} words"
        }
        return BookResult(target.path, target.description, status, note, parts = parts, origin = target.origin)
    }

    /** A phrase's uses in the whole book against its limit, with the chapters that use it most. */
    private fun phrase(target: BookTarget, counts: List<ChapterCounts>, final: Boolean): BookResult? {
        val phrase = target.phrase!!
        val per = counts.map { it to (it.phrases[phrase] ?: 0) }.filter { it.second > 0 }
        val total = per.sumOf { it.second }
        val range = target.range
        val times = count(total, "time")
        val (status, note) = when {
            !range.withinMax(total) -> VerificationStatus.VIOLATED to "used $times, ${CountRange.format(total - range.max!!)} too many"
            !range.meetsMin(total) -> if (final) VerificationStatus.VIOLATED to "used $times" else return null
            else -> VerificationStatus.SATISFIED to "used $times"
        }
        val parts = if (status == VerificationStatus.VIOLATED) {
            per.sortedWith(compareByDescending<Pair<ChapterCounts, Int>> { it.second }.thenBy { it.first.chapter.order })
                .map { (c, n) -> BookPart(c.chapter, VerificationStatus.VIOLATED, count(n, "time")) }
        } else {
            emptyList()
        }
        return BookResult(target.path, target.description, status, note, parts = parts, origin = target.origin)
    }

    /** The finishing checks of `--final`: no placeholders left and every chapter written. */
    private fun finishing(counts: List<ChapterCounts>): List<BookResult> {
        val withPlaceholders = counts.filter { it.placeholders > 0 }
        val placeholders = withPlaceholders.sumOf { it.placeholders }
        val unwritten = counts.filter { it.unwritten }
        return listOf(
            BookResult(
                FINAL_PLACEHOLDERS, "No placeholders left",
                if (placeholders == 0) VerificationStatus.SATISFIED else VerificationStatus.VIOLATED,
                if (placeholders == 0) "none" else "${count(placeholders, "placeholder")} in ${count(withPlaceholders.size, "chapter")}",
                parts = withPlaceholders.map { BookPart(it.chapter, VerificationStatus.VIOLATED, count(it.placeholders, "placeholder")) },
            ),
            BookResult(
                FINAL_WRITTEN, "Every chapter written",
                if (unwritten.isEmpty()) VerificationStatus.SATISFIED else VerificationStatus.VIOLATED,
                if (unwritten.isEmpty()) "${count(counts.size, "chapter")} written" else "${count(unwritten.size, "chapter")} not written yet",
                parts = unwritten.map { BookPart(it.chapter, VerificationStatus.VIOLATED, "not written yet") },
            ),
        )
    }

    /** The path of the finishing check for placeholders. */
    const val FINAL_PLACEHOLDERS: String = "final.placeholders"

    /** The path of the finishing check for unwritten chapters. */
    const val FINAL_WRITTEN: String = "final.written"

    private fun count(n: Int, noun: String, plural: String = noun + "s"): String =
        "${CountRange.format(n)} ${if (n == 1) noun else plural}"
}
