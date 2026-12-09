package ie.stu.arbiter.eval

import ie.stu.arbiter.book.BookAggregator
import ie.stu.arbiter.book.BookPlanner
import ie.stu.arbiter.book.BookReport
import ie.stu.arbiter.book.BookResult
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.steps.Requirements
import ie.stu.arbiter.steps.StepRunner
import ie.stu.arbiter.verifier.Polarity

/**
 * What happened to one case in an eval run, before scoring.
 *
 * @property case the case.
 * @property chapter the chapter that was verified, or null when the case could not be loaded or is a book case.
 * @property source the manuscript source description, if loaded.
 * @property contracts the contract set the case was verified against, or null when not loaded or a book case.
 * @property runs one entry per attempted or skipped repetition (always `repeat` entries).
 * @property error why the case could not be loaded, or null.
 * @property warnings chapter and contract warnings (rendered).
 * @property chapters a book case's chapters, in reading order.
 * @property scopes a book case's chapter scopes (as written in `expected.yaml`) with the chapter each names.
 */
internal data class CaseOutcome(
    val case: EvalCase,
    val chapter: ChapterRef?,
    val source: String?,
    val contracts: ContractSet?,
    val runs: List<RunOutcome>,
    val error: String? = null,
    val warnings: List<String> = emptyList(),
    val chapters: List<ChapterRef> = emptyList(),
    val scopes: Map<String, ChapterRef> = emptyMap(),
)

/**
 * One repetition of a case.
 *
 * @property run 1-based repetition number.
 * @property report the verifier's report (complete, or partial after a failure), or null. Null for a book case.
 * @property error why the run did not complete, or null.
 * @property book what a book case's run produced; null for a chapter case.
 */
internal data class RunOutcome(
    val run: Int,
    val report: ChapterVerificationReport?,
    val error: String? = null,
    val book: BookRun? = null,
) {
    /** The chapter reports of the run. */
    val reports: List<ChapterVerificationReport> get() = book?.reports ?: listOfNotNull(report)

    /** Every result the model gave: chapter results, then a book case's shares of book contracts and comparisons. */
    val modelResults: List<VerificationResult>
        get() = if (book == null) report?.results.orEmpty() else book.reports.flatMap { it.results } + book.derived.values.flatMap { it.values } + book.across.values

    /** How long verifying took, when known. */
    val durationMs: Long? get() = book?.durationMs ?: report?.stats?.durationMs

    /** LLM calls made, retries and comparison steps included. */
    val llmCalls: Int get() = reports.sumOf { it.stats.llmCalls } + (book?.stepCalls ?: 0)

    /** Results reused from a cache. */
    val cacheHits: Int get() = reports.sumOf { it.stats.cacheHits }

    /** Prompt tokens reported, if any. */
    val promptTokens: Long? get() = sumOrNull(reports.map { it.stats.promptTokens } + book?.stepPromptTokens)

    /** Output tokens reported, if any. */
    val outputTokens: Long? get() = sumOrNull(reports.map { it.stats.outputTokens } + book?.stepOutputTokens)

    private fun sumOrNull(values: List<Long?>): Long? = values.filterNotNull().takeIf { it.isNotEmpty() }?.sum()
}

/**
 * What one run of a book case produced (decision 0707).
 *
 * @property reports each chapter's report, in reading order: its own contracts and its `see` comparisons.
 * @property book the Book section, or null when it could not be computed.
 * @property derived each chapter's results for its shares of the book contracts, by chapter id and derived path.
 * @property across each `across` comparison's result, by path.
 * @property durationMs wall-clock time of the run: every chapter, the comparisons and the Book section.
 * @property stepCalls LLM calls made by the comparison steps (not in the chapter reports' stats).
 * @property stepPromptTokens prompt tokens those calls reported, if any.
 * @property stepOutputTokens output tokens those calls reported, if any.
 */
internal data class BookRun(
    val reports: List<ChapterVerificationReport>,
    val book: BookReport?,
    val derived: Map<String, Map<String, VerificationResult>>,
    val across: Map<String, VerificationResult>,
    val durationMs: Long,
    val stepCalls: Int = 0,
    val stepPromptTokens: Long? = null,
    val stepOutputTokens: Long? = null,
)

/** One result as scoring sees it: a chapter's result, a share of a book contract, or a Book-section result. */
internal data class ScoredResult(
    val status: VerificationStatus,
    val category: String,
    val description: String?,
    val confidence: Confidence? = null,
    val evidenceQuotes: Int = 0,
    val evidenceVerified: Int = 0,
    val note: String? = null,
    val error: String? = null,
    val parts: List<TrialPart> = emptyList(),
    val compared: Boolean = false,
    val dismissed: Boolean = false,
    val readings: List<VerificationStatus> = emptyList(),
)

/** Turns [CaseOutcome]s into an [EvalReport] (decisions 0702 and 0707). Pure. */
internal object EvalScoring {

    /** Row labels of the confusion matrix (expected statuses). */
    val CONFUSION_ROWS: List<String> = listOf(
        VerificationStatus.SATISFIED, VerificationStatus.PARTIAL, VerificationStatus.NOT_FOUND, VerificationStatus.VIOLATED,
    ).map(ConfusionMatrix::label)

    /** Column labels of the confusion matrix (actual statuses, then missing). */
    val CONFUSION_COLUMNS: List<String> =
        CONFUSION_ROWS + ConfusionMatrix.label(VerificationStatus.ERROR) + ConfusionMatrix.MISSING

    /** The category label of continuity results and shares. */
    const val CONTINUITY: String = "continuity"

    /**
     * Scores one run of [case]: one trial per expected verdict, in file order. A book case's chapter scopes are
     * resolved by [scopes].
     */
    fun trials(
        case: EvalCase,
        contracts: ContractSet?,
        run: RunOutcome,
        caseError: String? = null,
        scopes: Map<String, ChapterRef> = emptyMap(),
    ): List<Trial> = if (case.manifest.book) bookTrials(case, run, caseError, scopes) else chapterTrials(case, contracts, run, caseError)

    private fun chapterTrials(case: EvalCase, contracts: ContractSet?, run: RunOutcome, caseError: String?): List<Trial> {
        val results: Map<ContractPath, VerificationResult> =
            run.report?.results?.associateBy { it.contract.path } ?: emptyMap()
        val known = contracts?.contracts?.associateBy { it.path } ?: emptyMap()
        return case.expected.map { exp ->
            val result = results[exp.path]
            val contract = result?.contract ?: known[exp.path]
            val category = contract?.category?.key ?: inferCategory(exp.path)
            if (result == null) {
                val reason = when {
                    caseError != null -> caseError
                    contracts != null && exp.path !in known -> "no contract with this path"
                    run.error != null -> run.error
                    else -> "no result"
                }
                missing(exp, category, contract?.description, reason)
            } else {
                trial(exp, scored(result, compared = false))
            }
        }
    }

    private fun bookTrials(case: EvalCase, run: RunOutcome, caseError: String?, scopes: Map<String, ChapterRef>): List<Trial> {
        val results = run.book?.let(::bookResults) ?: emptyMap()
        return case.expected.map { exp ->
            val key = canonicalKey(exp, scopes)
            val result = key?.let { results[it] }
            if (result == null) {
                val reason = when {
                    caseError != null -> caseError
                    key == null -> "the scope '${exp.scope}' names no chapter"
                    run.error != null -> run.error
                    run.book == null -> "no result"
                    exp.isBookScope -> "no result with this path in the Book section"
                    else -> "no result with this path in ${scopes[exp.scope]?.let(::label) ?: exp.scope}"
                }
                missing(exp, inferCategory(exp.path), null, reason)
            } else {
                trial(exp, result)
            }
        }
    }

    private fun missing(exp: ExpectedVerdict, category: String, description: String?, reason: String) = Trial(
        path = exp.key, category = category, tags = exp.tags, description = description,
        acceptable = exp.acceptable, outcome = TrialOutcome.MISSING, missingReason = reason,
    )

    private fun trial(exp: ExpectedVerdict, r: ScoredResult) = Trial(
        path = exp.key,
        category = r.category,
        tags = exp.tags,
        description = r.description,
        acceptable = exp.acceptable,
        actual = r.status,
        outcome = if (exp.accepts(r.status)) TrialOutcome.PASS else TrialOutcome.FAIL,
        confidence = r.confidence,
        evidenceQuotes = r.evidenceQuotes,
        evidenceVerified = r.evidenceVerified,
        note = r.note,
        error = r.error,
        parts = r.parts,
        compared = r.compared,
        dismissed = r.dismissed,
        readings = r.readings,
    )

    /**
     * The key under which a book case's results are compared: `book/<path>` for the Book section, `<order>/<path>`
     * for a chapter's results. Null when the scope names no chapter.
     */
    fun canonicalKey(exp: ExpectedVerdict, scopes: Map<String, ChapterRef>): String? = when {
        exp.scope == null -> exp.path.value
        exp.isBookScope -> "${ExpectedVerdict.BOOK_SCOPE}/${exp.path.value}"
        else -> scopes[exp.scope]?.let { "${it.order}/${exp.path.value}" }
    }

    /**
     * Every result of a book case's run under its canonical key: each chapter's own results, its shares of the book
     * contracts, then the Book section.
     */
    fun bookResults(run: BookRun): Map<String, ScoredResult> {
        val out = LinkedHashMap<String, ScoredResult>()
        val orders = HashMap<String, Int>()
        for (report in run.reports) {
            orders[report.chapter.id] = report.chapter.order
            for (r in report.results) out["${report.chapter.order}/${r.contract.path.value}"] = scored(r, Requirements.isCompared(r.contract))
        }
        for ((id, shares) in run.derived) {
            val order = orders[id] ?: continue
            for ((path, r) in shares) out["$order/$path"] = scored(r, compared = false)
        }
        run.book?.results?.forEach { b -> out["${ExpectedVerdict.BOOK_SCOPE}/${b.path}"] = scored(b, run.across[b.path]) }
        return out
    }

    /** Every result key of a chapter or book run with its status, for agreement between runs. */
    private fun statuses(run: RunOutcome): Map<String, VerificationStatus> = when {
        run.book != null -> bookResults(run.book).mapValues { it.value.status }
        else -> run.report?.results?.associate { it.contract.path.value to it.status } ?: emptyMap()
    }

    private fun scored(r: VerificationResult, compared: Boolean) = ScoredResult(
        status = r.status,
        category = categoryOf(r.contract.path, r.contract.category),
        description = r.contract.description,
        confidence = r.confidence,
        evidenceQuotes = r.evidence.size,
        evidenceVerified = r.evidence.count { it.verified },
        note = r.note,
        error = r.error,
        compared = compared,
        dismissed = compared && StepRunner.wasDismissed(r),
        readings = r.readings,
    )

    private fun scored(b: BookResult, across: VerificationResult?): ScoredResult {
        val compared = b.category == ContractCategory.ACROSS
        return ScoredResult(
            status = b.status,
            category = if (b.path == BookAggregator.CONTINUITY_PATH) CONTINUITY else b.category?.key ?: inferCategory(ContractPath(b.path)),
            description = b.description,
            confidence = across?.confidence,
            evidenceQuotes = across?.evidence?.size ?: 0,
            evidenceVerified = across?.evidence?.count { it.verified } ?: 0,
            note = b.note,
            error = across?.error,
            parts = b.parts.map { TrialPart(label(it.chapter), it.status, it.note) },
            compared = compared,
            dismissed = compared && across != null && StepRunner.wasDismissed(across),
        )
    }

    private fun label(ref: ChapterRef): String = "${ref.order}. ${ref.displayName}"

    /** The category of a result: its contract's, or `continuity` for the shares of continuity. */
    private fun categoryOf(path: ContractPath, category: ContractCategory): String =
        if (path.value.startsWith(BookPlanner.CONTINUITY_PREFIX)) CONTINUITY else category.key

    /**
     * The category key a path names by its first segment (`must_occur[2]` → `must_occur`), else the segment. A
     * derived path names its book contract's category (`book.canon[0]` → `canon`); continuity is `continuity`.
     */
    fun inferCategory(path: ContractPath): String {
        val value = path.value
        if (value == BookAggregator.CONTINUITY_PATH || value.startsWith(BookPlanner.CONTINUITY_PREFIX)) return CONTINUITY
        val segments = if (value.startsWith(BookPlanner.BOOK_PREFIX)) ContractPath(value.removePrefix(BookPlanner.BOOK_PREFIX)).segments else path.segments
        val head = segments.first().substringBefore('[')
        return ContractCategory.fromKey(head)?.key ?: head
    }

    /** Builds the whole report. */
    fun report(
        outcomes: List<CaseOutcome>,
        repeat: Int,
        wallMs: Long,
        corpus: String?,
        aborted: String?,
        includeRawReports: Boolean,
    ): EvalReport {
        val warnings = mutableListOf<String>()
        val cases = outcomes.map { outcome -> caseReport(outcome, includeRawReports, warnings) }
        val trials = cases.flatMap { c -> c.runs.flatMap { it.trials } }
        val runs = outcomes.flatMap { it.runs }
        val reports = runs.flatMap { it.reports }
        val results = runs.flatMap { it.modelResults }

        val categoryOrder = ContractCategory.entries.map { it.key }
        val byCategory = trials.groupBy { it.category }
            .toSortedMap(compareBy<String> { categoryOrder.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }.thenBy { it })
            .mapValues { (_, ts) -> Metrics.of(ts) }
        val byTag = trials.flatMap { t -> t.tags.map { it to t } }
            .groupBy({ it.first }, { it.second })
            .toSortedMap()
            .mapValues { (_, ts) -> Metrics.of(ts) }

        val agreement = if (repeat > 1) {
            val perCase = cases.mapNotNull { it.agreement }
            AgreementStats(
                runs = repeat,
                contracts = perCase.sumOf { it.contracts },
                unanimous = perCase.sumOf { it.unanimous },
                rate = rate(perCase.sumOf { it.unanimous }, perCase.sumOf { it.contracts }),
                disagreements = perCase.flatMap { it.disagreements },
            )
        } else {
            null
        }
        val verifyMs = runs.sumOf { it.durationMs ?: 0L }

        return EvalReport(
            corpus = corpus,
            backend = reports.map { it.stats.backend }.distinct().joinToString(", ").ifEmpty { null },
            model = reports.map { it.stats.model }.distinct().joinToString(", ").ifEmpty { null },
            promptVersions = reports.map { it.stats.promptVersion }.distinct(),
            repeat = repeat,
            aborted = aborted,
            overall = Metrics.of(trials),
            byCategory = byCategory,
            byTag = byTag,
            confusion = confusion(trials),
            errors = results.count { it.status == VerificationStatus.ERROR },
            evidence = evidence(results),
            timing = TimingStats(
                wallMs = wallMs,
                verifyMs = verifyMs,
                results = results.size,
                meanPerContractMs = if (results.isEmpty()) null else verifyMs.toDouble() / results.size,
            ),
            tokens = TokenStats(
                llmCalls = runs.sumOf { it.llmCalls },
                cacheHits = runs.sumOf { it.cacheHits },
                promptTokens = sumOrNull(runs.map { it.promptTokens }),
                outputTokens = sumOrNull(runs.map { it.outputTokens }),
            ),
            agreement = agreement,
            confirmation = confirmation(trials),
            secondReadings = secondReadings(trials),
            cases = cases,
            warnings = warnings,
        )
    }

    private fun caseReport(outcome: CaseOutcome, includeRaw: Boolean, warnings: MutableList<String>): CaseReport {
        val case = outcome.case
        val runs = outcome.runs.map { run ->
            val trials = trials(case, outcome.contracts, run, outcome.error, outcome.scopes)
            RunReport(
                run = run.run,
                error = run.error ?: outcome.error,
                metrics = Metrics.of(trials),
                durationMs = run.durationMs,
                llmCalls = run.llmCalls,
                cacheHits = run.cacheHits,
                promptTokens = run.promptTokens,
                outputTokens = run.outputTokens,
                trials = trials,
                report = if (includeRaw) run.report else null,
                reports = if (includeRaw) run.book?.reports.orEmpty() else emptyList(),
                stepCalls = run.book?.stepCalls ?: 0,
            )
        }
        val (unscored, unmatched) = if (case.manifest.book) bookCoverage(outcome) else chapterCoverage(outcome)
        outcome.error?.let { warnings += "${case.name}: could not run: $it" }
        unmatched.forEach { warnings += "${case.name}: expected.yaml names '$it', but ${if (case.manifest.book) "no run produced such a result" else "the contract set has no such contract"}" }
        unscored.forEach { warnings += "${case.name}: ${if (case.manifest.book) "result" else "contract"} '$it' has no expected verdict (not scored)" }
        outcome.warnings.forEach { warnings += "${case.name}: $it" }

        return CaseReport(
            name = case.name,
            title = case.manifest.title,
            tags = case.manifest.tags,
            chapter = outcome.chapter,
            source = outcome.source,
            contractSources = outcome.contracts?.sources ?: emptyList(),
            contracts = outcome.contracts?.contracts?.size ?: 0,
            error = outcome.error,
            metrics = runs.fold(Metrics.EMPTY) { acc, r -> acc + r.metrics },
            runs = runs,
            unscored = unscored,
            unmatched = unmatched,
            agreement = if (outcome.runs.size > 1) agreement(case.name, outcome.runs) else null,
            warnings = outcome.warnings,
            book = case.manifest.book,
            chapters = outcome.chapters,
        )
    }

    /** A chapter case's contracts without an expected verdict, and its expected paths without a contract. */
    private fun chapterCoverage(outcome: CaseOutcome): Pair<List<String>, List<String>> {
        val contracts = outcome.contracts ?: return emptyList<String>() to emptyList()
        val contractPaths = contracts.contracts.map { it.path }
        val expectedPaths = outcome.case.expected.map { it.path }.toSet()
        val unscored = contractPaths.filter { it !in expectedPaths }.map { it.value }
        val unmatched = outcome.case.expected.map { it.path }.filter { it !in contractPaths.toSet() }.map { it.value }
        return unscored to unmatched
    }

    /**
     * A book case's results without an expected verdict (a chapter's own results, its shares of the book contracts,
     * and the Book section's), and its expected keys that no completed run produced.
     */
    private fun bookCoverage(outcome: CaseOutcome): Pair<List<String>, List<String>> {
        val completed = outcome.runs.filter { it.error == null && it.book != null }
        if (completed.isEmpty()) return emptyList<String>() to emptyList()
        val produced = completed.flatMap { bookResults(it.book!!).keys }.toCollection(LinkedHashSet())
        val expected = outcome.case.expected.associateBy { canonicalKey(it, outcome.scopes) }
        val unscored = produced.filter { it !in expected }
        val unmatched = expected.filterKeys { it == null || it !in produced }.values.map { it.key }
        return unscored to unmatched
    }

    /** Agreement over the results present in every repetition of one case. */
    fun agreement(caseName: String, runs: List<RunOutcome>): AgreementStats {
        val perRun = runs.map(::statuses)
        val order = perRun.firstOrNull { it.isNotEmpty() }?.keys?.toList() ?: emptyList()
        val comparable = order.filter { key -> perRun.all { key in it } }
        val disagreements = comparable.mapNotNull { key ->
            val statuses = perRun.map { it.getValue(key) }
            if (statuses.distinct().size > 1) Disagreement(caseName, key, statuses) else null
        }
        val unanimous = comparable.size - disagreements.size
        return AgreementStats(runs.size, comparable.size, unanimous, rate(unanimous, comparable.size), disagreements)
    }

    /**
     * What confirmation changed for results decided in steps (decision 0707), or null when no trial was. A "problem"
     * is VIOLATED; one the decision found and confirmation dismissed counts before confirmation.
     */
    fun confirmation(trials: List<Trial>): ConfirmationStats? {
        val compared = trials.filter { it.compared && it.actual != null }
        if (compared.isEmpty()) return null
        val pass = compared.filter { it.acceptable.first() == VerificationStatus.SATISFIED }
        val problem = compared.filter { it.acceptable.first() == VerificationStatus.VIOLATED }
        return ConfirmationStats(
            comparisons = compared.size,
            dismissed = compared.count { it.dismissed },
            expectedPass = pass.size,
            falseAlarms = pass.count { it.actual == VerificationStatus.VIOLATED },
            falseAlarmsBeforeConfirmation = pass.count { it.actual == VerificationStatus.VIOLATED || it.dismissed },
            expectedProblem = problem.size,
            caught = problem.count { it.actual == VerificationStatus.VIOLATED },
            caughtBeforeConfirmation = problem.count { it.actual == VerificationStatus.VIOLATED || it.dismissed },
        )
    }

    /**
     * What second readings changed (decision 0504), or null when no trial's verdict was read more than once. Each
     * re-read trial's first reading is scored as if it had been reported, and compared with the reported verdict.
     */
    fun secondReadings(trials: List<Trial>): SecondReadingStats? {
        val reread = trials.filter { it.readings.isNotEmpty() && it.actual != null }
        if (reread.isEmpty()) return null
        fun firstPasses(t: Trial) = t.readings.first() in t.acceptable
        val fixed = reread.count { !firstPasses(it) && it.outcome == TrialOutcome.PASS }
        val broken = reread.count { firstPasses(it) && it.outcome != TrialOutcome.PASS }
        val passed = trials.count { it.outcome == TrialOutcome.PASS }
        return SecondReadingStats(
            reread = reread.size,
            thirdReadings = reread.count { it.readings.size > 2 },
            changed = reread.count { it.actual != it.readings.first() },
            fixed = fixed,
            broken = broken,
            trials = trials.size,
            passedFirstReadings = passed - fixed + broken,
            passed = passed,
        )
    }

    /** The confusion matrix over [trials]: rows by preferred expected status, columns by actual status. */
    fun confusion(trials: List<Trial>): ConfusionMatrix {
        val counts = Array(CONFUSION_ROWS.size) { IntArray(CONFUSION_COLUMNS.size) }
        for (t in trials) {
            val row = CONFUSION_ROWS.indexOf(ConfusionMatrix.label(t.acceptable.first()))
            val column = CONFUSION_COLUMNS.indexOf(t.actual?.let(ConfusionMatrix::label) ?: ConfusionMatrix.MISSING)
            if (row >= 0 && column >= 0) counts[row][column]++
        }
        return ConfusionMatrix(CONFUSION_ROWS, CONFUSION_COLUMNS, counts.map { it.toList() })
    }

    /** Evidence statistics over [results] (see [EvidenceStats]). */
    fun evidence(results: List<VerificationResult>): EvidenceStats {
        val quotes = results.sumOf { it.evidence.size }
        val verified = results.sumOf { r -> r.evidence.count { it.verified } }
        val needing = results.filter(::needsEvidence)
        val withVerified = needing.count { r -> r.evidence.any { it.verified } }
        return EvidenceStats(quotes, verified, rate(verified, quotes), needing.size, withVerified, rate(withVerified, needing.size))
    }

    /**
     * True for verdicts that should cite the text: positive findings, except an absent `must_not` anti-pattern or
     * an uncontradicted `canon` fact.
     */
    fun needsEvidence(result: VerificationResult): Boolean = when (result.status) {
        VerificationStatus.SATISFIED -> Polarity.of(result.contract.category) != Polarity.NEGATIVE
        VerificationStatus.PARTIAL, VerificationStatus.VIOLATED -> true
        VerificationStatus.NOT_FOUND, VerificationStatus.ERROR, VerificationStatus.SKIPPED -> false
    }

    private fun rate(part: Int, whole: Int): Double? = if (whole == 0) null else part.toDouble() / whole

    private fun sumOrNull(values: List<Long?>): Long? = values.filterNotNull().takeIf { it.isNotEmpty() }?.sum()
}
