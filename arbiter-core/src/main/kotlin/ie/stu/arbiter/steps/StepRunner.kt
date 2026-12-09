package ie.stu.arbiter.steps

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.LlmOutputTruncatedException
import ie.stu.arbiter.cache.CacheKeys
import ie.stu.arbiter.cache.TextHasher
import ie.stu.arbiter.cache.sha256Hex
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.isBackendUnavailable
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.llm.LlmOptions
import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.llm.ReasoningEffort
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.text.QuoteLocator
import ie.stu.arbiter.text.TextNormalizer
import ie.stu.arbiter.text.TolerantQuoteLocator
import ie.stu.arbiter.text.TypographicNormalizer
import ie.stu.arbiter.verifier.EvidenceVerifier
import ie.stu.arbiter.verifier.OutputBudget
import ie.stu.arbiter.verifier.Polarity
import ie.stu.arbiter.verifier.ScopedText
import ie.stu.arbiter.verifier.Verdict
import ie.stu.arbiter.verifier.VerifyOptions

/**
 * Runs the comparison steps for a set of requirements (decision 1009):
 * 1. **Split:** the questions come from [Split]; no model call.
 * 2. **Notes:** each chapter is asked every question it has in a round, in one call (up to `maxBatchSize`
 *    questions), at the LOW reasoning tier. Every note's quote is located in the chapter; notes whose quote is not
 *    found are dropped and counted. Two-round requirements note their sources first, then carry those notes into the
 *    other chapters' questions.
 * 3. **Decide:** one call per requirement with the notes only (never chapter text), at the MEDIUM tier. The cited
 *    notes' quotes become the evidence, so a decision cannot invent a quote.
 * 4. **Confirm:** a decision that finds a problem (contradicted, present, borderline) is read again against the
 *    paragraphs around the cited quotes, and may be dismissed.
 *
 * No call carries more than one chapter's text. Every step is cached ([StepCache]); with a null [cache] nothing is
 * read or written.
 *
 * @param load reads a chapter; null when it cannot be read.
 * @param progress told when a unit of work that needs the model starts.
 */
class StepRunner(
    private val llm: LlmClient,
    private val cache: StepCache?,
    private val options: VerifyOptions,
    private val load: suspend (ChapterRef) -> ManuscriptChapter?,
    private val progress: suspend (StepProgress) -> Unit = {},
    normalizer: TextNormalizer = TypographicNormalizer(),
    quoteLocator: QuoteLocator = TolerantQuoteLocator(normalizer),
) {
    private val evidence = EvidenceVerifier(quoteLocator)
    private val hasher = TextHasher(normalizer)
    private val llmFingerprint = CacheKeys.llmFingerprint(llm.descriptor)
    private val loaded = HashMap<String, Loaded>()

    private sealed interface Loaded {
        data class Text(val chapter: ManuscriptChapter, val hash: String) : Loaded
        data object Unwritten : Loaded
        data object Unreadable : Loaded
    }

    private class StepFailure(override val message: String) : Exception(message)

    /**
     * The outcome of every requirement in [requirements], in their order. Calls the model for whatever the cache
     * does not hold.
     *
     * @throws ArbiterException when the backend becomes unavailable (`isBackendUnavailable`); other failures become
     *   ERROR results.
     */
    suspend fun run(requirements: List<Requirement>): Map<String, StepOutcome> = Run(live = true).execute(requirements)

    /**
     * The outcomes the cache holds for the chapters' current text, without calling the model. Requirements it cannot
     * answer completely are left out.
     */
    suspend fun peek(requirements: List<Requirement>): Map<String, StepOutcome> =
        if (cache == null) emptyMap() else Run(live = false).execute(requirements)

    private suspend fun chapter(ref: ChapterRef): Loaded = loaded.getOrPut(ref.id) {
        val chapter = load(ref)
        when {
            chapter == null -> Loaded.Unreadable
            chapter.text.isBlank() -> Loaded.Unwritten
            else -> Loaded.Text(chapter, hasher.hash(chapter.text))
        }
    }

    private inner class Run(val live: Boolean) {
        /** Notes by chapter id, then by question. */
        val notes = HashMap<String, MutableMap<String, NoteSet>>()

        /** Chapters whose notes could not be taken, with why. */
        val failed = HashMap<String, String>()

        /** (chapter id, question) pairs the cache did not hold, when not [live]. */
        val absent = HashSet<Pair<String, String>>()

        var confirms = 0

        suspend fun execute(requirements: List<Requirement>): Map<String, StepOutcome> {
            val out = HashMap<String, StepOutcome>()
            takeNotes(requirements.flatMap { r -> r.firstRound.map { it to Split.firstQuestion(r) } })

            val questions = HashMap<String, Map<String, String>>()
            val second = ArrayList<Pair<ChapterRef, String>>()
            for (r in requirements) {
                val asked = LinkedHashMap<String, String>()
                r.firstRound.forEach { asked[it.id] = Split.firstQuestion(r) }
                if (r.twoRounds) {
                    val blocked = sourceProblem(r)
                    if (blocked != null) {
                        out[r.key] = blocked
                        continue
                    }
                    val first = Split.firstQuestion(r)
                    if (r.sources.any { (it.id to first) in absent }) continue
                    val carried = r.sources.map { it to notes[it.id]?.get(first)?.notes.orEmpty() }
                    val question = Split.carriedQuestion(r, carried)
                    for (c in r.carriedTo) {
                        asked[c.id] = question
                        second += c to question
                    }
                }
                questions[r.key] = asked
            }
            takeNotes(second)

            val pending = requirements.filter { it.key !in out && it.key in questions }
            for ((index, r) in pending.withIndex()) {
                decide(r, questions.getValue(r.key), index + 1, pending.size)?.let { out[r.key] = it }
            }
            return requirements.mapNotNull { r -> out[r.key]?.let { r.key to it } }.toMap(LinkedHashMap())
        }

        /** Takes the notes for [jobs] (chapter, question) the run does not have yet, one call per chapter. */
        suspend fun takeNotes(jobs: List<Pair<ChapterRef, String>>) {
            val byChapter = LinkedHashMap<String, Pair<ChapterRef, LinkedHashSet<String>>>()
            for ((ref, question) in jobs) byChapter.getOrPut(ref.id) { ref to LinkedHashSet() }.second += question
            val calls = ArrayList<Triple<ChapterRef, Loaded.Text, List<String>>>()
            for ((ref, wanted) in byChapter.values) {
                val text = chapter(ref) as? Loaded.Text ?: continue
                val have = notes.getOrPut(ref.id) { HashMap() }
                val missing = ArrayList<String>()
                for (question in wanted) {
                    if (question in have) continue
                    val hit = cache?.notes(ref.id, notesKey(text.hash, question))
                    if (hit != null) have[question] = hit else missing += question
                }
                if (missing.isEmpty()) continue
                if (live) calls += Triple(ref, text, missing) else missing.forEach { absent += ref.id to it }
            }
            for ((index, call) in calls.withIndex()) {
                val (ref, text, missing) = call
                progress(StepProgress(Step.NOTES, ref, index + 1, calls.size))
                try {
                    for (chunk in missing.chunked(options.maxBatchSize.coerceAtLeast(1))) {
                        val taken = callNotes(text.chapter, chunk)
                        notes.getValue(ref.id).putAll(taken)
                        cache?.putNotes(ref.id, taken.mapKeys { notesKey(text.hash, it.key) })
                    }
                } catch (e: StepFailure) {
                    failed[ref.id] = e.message
                }
            }
        }

        /** SKIPPED or ERROR when a source of [r] has no text, cannot be read or could not be noted; else null. */
        suspend fun sourceProblem(r: Requirement): StepOutcome? {
            for (source in r.sources) {
                when (chapter(source)) {
                    Loaded.Unwritten -> return StepOutcome(
                        r,
                        VerificationResult.skipped(r.contract, "Not checked: ${Split.label(source)}, which it refers to, has no text yet."),
                        unwritten = listOf(source),
                    )
                    Loaded.Unreadable -> return error(r, "${Split.label(source)}, which it refers to, could not be read.")
                    is Loaded.Text -> failed[source.id]?.let { return error(r, "The notes on ${Split.label(source)} could not be taken: $it") }
                }
            }
            return null
        }

        suspend fun decide(r: Requirement, asked: Map<String, String>, index: Int, total: Int): StepOutcome? {
            val category = r.contract.category
            val polarity = Polarity.of(category)
            val perChapter = LinkedHashMap<String, NoteSet>()
            val texts = HashMap<String, String>()
            val unwritten = ArrayList<ChapterRef>()
            for (c in r.scope) {
                when (val loadedChapter = chapter(c)) {
                    Loaded.Unreadable -> return error(r, "${Split.label(c)} could not be read.")
                    Loaded.Unwritten -> unwritten += c
                    is Loaded.Text -> {
                        failed[c.id]?.let { return error(r, "The notes on ${Split.label(c)} could not be taken: $it") }
                        val question = asked[c.id] ?: continue
                        if ((c.id to question) in absent) return null
                        perChapter[c.id] = notes[c.id]?.get(question) ?: return null
                        texts[c.id] = loadedChapter.chapter.text
                    }
                }
            }
            val questions = r.scope.mapNotNull { c -> asked[c.id]?.let { c.id to it } }.toMap(LinkedHashMap())
            var n = 0
            val numbered = r.scope.filter { it.id in perChapter }.map { c ->
                NumberedChapter(c, perChapter.getValue(c.id).notes.map { "n${++n}" to it })
            }
            val byId = LinkedHashMap<String, Pair<ChapterRef, Note>>()
            numbered.forEach { c -> c.notes.forEach { (id, note) -> byId[id] = c.ref to note } }
            val dropped = perChapter.values.sumOf { it.dropped }
            fun outcome(status: VerificationStatus, confidence: Confidence, note: String, cited: List<Pair<ChapterRef, Note>>) =
                finish(r, status, confidence, note, cited, questions, perChapter, unwritten, dropped)

            if (byId.isEmpty()) {
                return if (polarity == Polarity.NEGATIVE) {
                    outcome(VerificationStatus.SATISFIED, Confidence.MEDIUM, "Nothing in the chapters compared bears on it.", emptyList())
                } else {
                    outcome(VerificationStatus.NOT_FOUND, Confidence.MEDIUM, "No chapter compared says anything about it.", emptyList())
                }
            }

            val key = decisionKey(r, perChapter, texts, unwritten)
            val cached = cache?.decision(key)?.let { c ->
                Verdict.parse(c.verdict, category)?.let { verdict ->
                    val cited = c.cited.mapNotNull { ref ->
                        byId.values.firstOrNull { (chapter, note) ->
                            chapter.id == ref.chapterId && note.span.start == ref.start && note.span.end == ref.end
                        }
                    }
                    Triple(Decision(verdict, c.confidence, c.explanation, emptyList()), cited, true)
                }
            }
            val (decision, cited) = if (cached != null) {
                cached.first to cached.second
            } else {
                if (!live) return null
                progress(StepProgress(Step.DECIDE, r.owner, index, total))
                val effort = effort(ReasoningEffort.MEDIUM)
                val budget = options.llmOptions.maxOutputTokens ?: OutputBudget.forCall(2, effort)
                val reply = try {
                    complete(budget, effort) { o -> DecidePrompt.request(r, numbered, unwritten, o) }
                } catch (e: StepFailure) {
                    return error(r, "The comparison could not be decided: ${e.message}")
                }
                val decision = DecidePrompt.parse(reply, category)
                    ?: return error(r, "The model's decision could not be read: it gave no valid verdict.")
                val cited = decision.cited.mapNotNull { byId[it] }
                cache?.putDecision(
                    key,
                    CachedDecision(decision.verdict.wire, decision.confidence, decision.explanation, cited.map { (c, note) -> CitedNote(c.id, note.span.start, note.span.end) }),
                )
                decision to cited
            }

            var status = decision.verdict.status
            var confidence = decision.confidence
            var note = decision.explanation
            if (cited.isEmpty() && EvidenceVerifier.needsQuote(category, status)) confidence = Confidence.LOW
            if (decision.verdict in TO_CONFIRM && cited.isNotEmpty()) {
                val passages = passages(cited, texts)
                val confirmKey = confirmKey(r, decision.verdict, passages)
                val confirmation = cache?.confirmation(confirmKey)?.let { Confirmation(it.upheld, it.reason) } ?: run {
                    if (!live) return null
                    progress(StepProgress(Step.CONFIRM, r.owner, ++confirms, 0))
                    val effort = effort(ReasoningEffort.MEDIUM)
                    val budget = options.llmOptions.maxOutputTokens ?: OutputBudget.forCall(2, effort)
                    val parsed = try {
                        ConfirmPrompt.parse(complete(budget, effort) { o -> ConfirmPrompt.request(r, decision.verdict, decision.explanation, passages, o) })
                    } catch (e: StepFailure) {
                        null
                    }
                    parsed?.also { cache?.putConfirmation(confirmKey, CachedConfirmation(it.upheld, it.reason)) }
                }
                when {
                    confirmation == null -> note = "$note (A closer look at the passages could not be completed.)".trim()
                    !confirmation.upheld -> {
                        status = VerificationStatus.SATISFIED
                        confidence = Confidence.LOW
                        val first = if (decision.explanation.isBlank()) "" else " (${decision.explanation.trimEnd('.')})"
                        note = "$DISMISSED_NOTE$first, but a closer look at the passages dismissed it: ${confirmation.reason}"
                    }
                }
            }
            return outcome(status, confidence, note, cited)
        }
    }

    /** The outcome of [r], applying the SKIPPED rule for unwritten chapters (plan §5.6). */
    private fun finish(
        r: Requirement,
        decided: VerificationStatus,
        confidence: Confidence,
        explanation: String,
        cited: List<Pair<ChapterRef, Note>>,
        questions: Map<String, String>,
        perChapter: Map<String, NoteSet>,
        unwritten: List<ChapterRef>,
        dropped: Int,
    ): StepOutcome {
        var status = decided
        var note = explanation.trim()
        val positive = Polarity.of(r.contract.category) == Polarity.POSITIVE
        if (positive && unwritten.isNotEmpty() && (status == VerificationStatus.PARTIAL || status == VerificationStatus.NOT_FOUND)) {
            status = VerificationStatus.SKIPPED
            val so = if (note.isEmpty()) "" else " So far: $note"
            note = "May still happen: ${unwritten.joinToString(", ") { Split.label(it) }} not written yet.$so"
        }
        if (dropped > 0) {
            note += (if (note.isEmpty()) "" else " ") +
                (if (dropped == 1) "(1 note was dropped: its quote is not in the text.)" else "($dropped notes were dropped: their quotes are not in the text.)")
        }
        val owner = r.owner?.id
        val evidence = cited.map { (ref, n) -> Evidence.located(n.quote, n.span, ref.takeIf { it.id != owner }) }
        val result = VerificationResult(r.contract, status, confidence, evidence, note.ifEmpty { null })
        val byChapter = LinkedHashMap<String, MutableList<Note>>()
        r.scope.forEach { c -> cited.filter { it.first.id == c.id }.takeIf { it.isNotEmpty() }?.let { byChapter[c.id] = it.map { p -> p.second }.toMutableList() } }
        return StepOutcome(r, result, questions, perChapter, byChapter, unwritten)
    }

    private fun error(r: Requirement, message: String): StepOutcome = StepOutcome(r, VerificationResult.error(r.contract, message))

    /** One notes call: [questions] about [chapter], each with its located notes. */
    private suspend fun callNotes(chapter: ManuscriptChapter, questions: List<String>): Map<String, NoteSet> {
        val ids = questions.indices.map { "q${it + 1}" }
        val effort = effort(ReasoningEffort.LOW)
        val budget = options.llmOptions.maxOutputTokens ?: OutputBudget.forCall(questions.size * 3, effort)
        val reply = complete(budget, effort) { o -> NotesPrompt.request(chapter, ids.zip(questions), o) }
        val parsed = NotesPrompt.parse(reply, ids)
            ?: throw StepFailure("the model's notes on ${chapter.ref.displayName} could not be read")
        val scope = ScopedText.whole(chapter)
        return questions.withIndex().associate { (i, question) -> question to locate(parsed[ids[i]].orEmpty(), scope) }
    }

    /** [raw] notes with their quotes located in [scope]; those not found are dropped and counted. */
    private fun locate(raw: List<RawNote>, scope: ScopedText): NoteSet {
        var dropped = 0
        val kept = ArrayList<Note>()
        val spans = HashSet<TextSpan>()
        for (note in raw) {
            if (kept.size >= NotesPrompt.MAX_NOTES) break
            val span = evidence.locate(note.quote, scope)
            if (span == null) {
                dropped++
                continue
            }
            if (spans.add(span)) kept += Note(note.fact, note.quote, span)
        }
        return NoteSet(kept.sortedBy { it.span.start }, dropped)
    }

    /**
     * Sends a request built by [build]. A reply cut off at the output limit is asked for again once with a larger
     * budget and the next seed, as the verifier does (decision 0910).
     */
    private suspend fun complete(budget: Int, effort: ReasoningEffort?, build: (LlmOptions) -> LlmRequest): String {
        var limit = budget
        var llmOptions = options.llmOptions
        var truncations = 0
        while (true) {
            try {
                return llm.complete(build(llmOptions.copy(reasoning = effort, maxOutputTokens = limit))).text
            } catch (e: LlmOutputTruncatedException) {
                if (++truncations >= 2) throw StepFailure("the model ran out of output tokens, even with a budget of $limit tokens")
                limit = OutputBudget.forRetry(limit)
                llmOptions = llmOptions.copy(seed = llmOptions.seed?.let { it + 1 })
            } catch (e: ArbiterException) {
                if (e.isBackendUnavailable) throw e
                throw StepFailure(e.message?.trim() ?: e::class.simpleName ?: "the model call failed")
            }
        }
    }

    private fun effort(tier: ReasoningEffort): ReasoningEffort? = if (options.reasoningOff) null else options.reasoning ?: tier

    private fun key(parts: List<String>): String = sha256Hex(parts.joinToString(SEPARATOR))

    private fun notesKey(textHash: String, question: String): String =
        key(listOf(NotesPrompt.VERSION, llmFingerprint, textHash, question))

    /** By the requirement and where its notes' quotes are (and what the text there says), not the notes' wording. */
    private fun decisionKey(r: Requirement, perChapter: Map<String, NoteSet>, texts: Map<String, String>, unwritten: List<ChapterRef>): String {
        val parts = mutableListOf(DecidePrompt.VERSION, llmFingerprint, r.contract.category.key, Split.decideQuestion(r), r.owner?.id.orEmpty())
        for (c in r.scope) {
            parts += c.id + "=" + when {
                unwritten.any { it.id == c.id } -> "unwritten"
                else -> {
                    val text = texts[c.id].orEmpty()
                    perChapter[c.id]?.notes.orEmpty().joinToString(",") { note ->
                        val located = if (note.span.end <= text.length) text.substring(note.span.start, note.span.end) else note.quote
                        "${note.span.start}-${note.span.end}:${hasher.hash(located)}"
                    }
                }
            }
        }
        return key(parts)
    }

    private fun confirmKey(r: Requirement, verdict: Verdict, passages: List<Pair<ChapterRef, String>>): String =
        key(listOf(ConfirmPrompt.VERSION, llmFingerprint, r.contract.category.key, Split.decideQuestion(r), verdict.wire) + passages.map { "${it.first.id}\n${it.second}" })

    /** The paragraphs around each cited note, merged per chapter, in reading order. */
    private fun passages(cited: List<Pair<ChapterRef, Note>>, texts: Map<String, String>): List<Pair<ChapterRef, String>> {
        val out = ArrayList<Pair<ChapterRef, String>>()
        val byChapter = LinkedHashMap<String, Pair<ChapterRef, MutableList<Note>>>()
        cited.forEach { (ref, note) -> byChapter.getOrPut(ref.id) { ref to ArrayList() }.second += note }
        for ((ref, notes) in byChapter.values) {
            val text = texts[ref.id] ?: continue
            val windows = notes.sortedBy { it.span.start }.map { window(text, it.span) }
            val merged = ArrayList<IntRange>()
            for (w in windows) {
                val last = merged.lastOrNull()
                if (last != null && w.first <= last.last + 1) merged[merged.lastIndex] = last.first..maxOf(last.last, w.last) else merged += w
            }
            for (range in merged) {
                if (out.size >= MAX_PASSAGES) break
                val passage = text.substring(range.first, range.last + 1)
                out += ref to if (passage.length > MAX_PASSAGE_CHARS) passage.take(MAX_PASSAGE_CHARS).trimEnd() + " …" else passage
            }
        }
        return out
    }

    companion object {
        /**
         * How the note of a result whose problem was dismissed on a closer look begins. The eval counts such results to
         * measure what confirmation changes (decision 0707).
         */
        const val DISMISSED_NOTE: String = "A first reading found a problem"

        /** True when [result] is a pass that a decision first judged a problem and confirmation dismissed. */
        fun wasDismissed(result: VerificationResult): Boolean =
            result.status == VerificationStatus.SATISFIED && result.note?.startsWith(DISMISSED_NOTE) == true

        private const val SEPARATOR = "\u0000"
        private const val MAX_PASSAGES = 6
        private const val MAX_PASSAGE_CHARS = 3000
        private val TO_CONFIRM = setOf(Verdict.CONTRADICTED, Verdict.PRESENT, Verdict.BORDERLINE)

        /** The paragraph holding [span] with one paragraph either side, as a range of [text]. */
        internal fun window(text: String, span: TextSpan): IntRange {
            val sep = ManuscriptChapter.PARAGRAPH_SEPARATOR
            fun startOf(i: Int): Int {
                val k = if (i <= 0) -1 else text.lastIndexOf(sep, i - 1)
                return if (k < 0) 0 else k + sep.length
            }
            fun endOf(i: Int): Int {
                val k = text.indexOf(sep, i)
                return if (k < 0) text.length else k
            }
            var start = startOf(span.start.coerceAtMost(text.length))
            if (start > 0) start = startOf(start - sep.length)
            var end = endOf(span.end.coerceAtMost(text.length))
            if (end < text.length) end = endOf(end + sep.length)
            return start until end
        }
    }
}
