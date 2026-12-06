package ie.stu.arbiter.eval

import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.verifier.Polarity

/**
 * What happened to one case in an eval run, before scoring.
 *
 * @property case the case.
 * @property chapter the chapter that was verified, or null when the case could not be loaded.
 * @property source the manuscript source description, if loaded.
 * @property contracts the contract set the case was verified against, or null when not loaded.
 * @property runs one entry per attempted or skipped repetition (always `repeat` entries).
 * @property error why the case could not be loaded, or null.
 * @property warnings chapter and contract warnings (rendered).
 */
internal data class CaseOutcome(
    val case: EvalCase,
    val chapter: ChapterRef?,
    val source: String?,
    val contracts: ContractSet?,
    val runs: List<RunOutcome>,
    val error: String? = null,
    val warnings: List<String> = emptyList(),
)

/**
 * One repetition of a case.
 *
 * @property run 1-based repetition number.
 * @property report the verifier's report (complete, or partial after a failure), or null.
 * @property error why the run did not complete, or null.
 */
internal data class RunOutcome(
    val run: Int,
    val report: ChapterVerificationReport?,
    val error: String? = null,
)

/** Turns [CaseOutcome]s into an [EvalReport] (decision 0702). Pure. */
internal object EvalScoring {

    /** Row labels of the confusion matrix (expected statuses). */
    val CONFUSION_ROWS: List<String> = listOf(
        VerificationStatus.SATISFIED, VerificationStatus.PARTIAL, VerificationStatus.NOT_FOUND, VerificationStatus.VIOLATED,
    ).map(ConfusionMatrix::label)

    /** Column labels of the confusion matrix (actual statuses, then missing). */
    val CONFUSION_COLUMNS: List<String> =
        CONFUSION_ROWS + ConfusionMatrix.label(VerificationStatus.ERROR) + ConfusionMatrix.MISSING

    /** Scores one run of [case]: one trial per expected verdict, in file order. */
    fun trials(case: EvalCase, contracts: ContractSet?, run: RunOutcome, caseError: String? = null): List<Trial> {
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
                Trial(
                    path = exp.path.value, category = category, tags = exp.tags, description = contract?.description,
                    acceptable = exp.acceptable, outcome = TrialOutcome.MISSING, missingReason = reason,
                )
            } else {
                Trial(
                    path = exp.path.value,
                    category = category,
                    tags = exp.tags,
                    description = result.contract.description,
                    acceptable = exp.acceptable,
                    actual = result.status,
                    outcome = if (exp.accepts(result.status)) TrialOutcome.PASS else TrialOutcome.FAIL,
                    confidence = result.confidence,
                    evidenceQuotes = result.evidence.size,
                    evidenceVerified = result.evidence.count { it.verified },
                    note = result.note,
                    error = result.error,
                )
            }
        }
    }

    /** The category key a path names by its first segment (`must_occur[2]` → `must_occur`), else the segment. */
    fun inferCategory(path: ContractPath): String {
        val head = path.segments.first().substringBefore('[')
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
        val reports = outcomes.flatMap { o -> o.runs.mapNotNull { it.report } }
        val results = reports.flatMap { it.results }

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
                verifyMs = reports.sumOf { it.stats.durationMs },
                results = results.size,
                meanPerContractMs = if (results.isEmpty()) null else reports.sumOf { it.stats.durationMs }.toDouble() / results.size,
            ),
            tokens = TokenStats(
                llmCalls = reports.sumOf { it.stats.llmCalls },
                cacheHits = reports.sumOf { it.stats.cacheHits },
                promptTokens = sumOrNull(reports.map { it.stats.promptTokens }),
                outputTokens = sumOrNull(reports.map { it.stats.outputTokens }),
            ),
            agreement = agreement,
            cases = cases,
            warnings = warnings,
        )
    }

    private fun caseReport(outcome: CaseOutcome, includeRaw: Boolean, warnings: MutableList<String>): CaseReport {
        val case = outcome.case
        val runs = outcome.runs.map { run ->
            val trials = trials(case, outcome.contracts, run, outcome.error)
            val stats = run.report?.stats
            RunReport(
                run = run.run,
                error = run.error ?: outcome.error,
                metrics = Metrics.of(trials),
                durationMs = stats?.durationMs,
                llmCalls = stats?.llmCalls ?: 0,
                cacheHits = stats?.cacheHits ?: 0,
                promptTokens = stats?.promptTokens,
                outputTokens = stats?.outputTokens,
                trials = trials,
                report = if (includeRaw) run.report else null,
            )
        }
        val contractPaths = outcome.contracts?.contracts?.map { it.path } ?: emptyList()
        val expectedPaths = case.expected.map { it.path }.toSet()
        val unscored = if (outcome.contracts == null) emptyList() else contractPaths.filter { it !in expectedPaths }.map { it.value }
        val unmatched = if (outcome.contracts == null) {
            emptyList()
        } else {
            case.expected.map { it.path }.filter { it !in contractPaths.toSet() }.map { it.value }
        }
        outcome.error?.let { warnings += "${case.name}: could not run: $it" }
        unmatched.forEach { warnings += "${case.name}: expected.yaml names '$it', but the contract set has no such contract" }
        unscored.forEach { warnings += "${case.name}: contract '$it' has no expected verdict (not scored)" }
        outcome.warnings.forEach { warnings += "${case.name}: $it" }

        return CaseReport(
            name = case.name,
            title = case.manifest.title,
            tags = case.manifest.tags,
            chapter = outcome.chapter,
            source = outcome.source,
            contractSources = outcome.contracts?.sources ?: emptyList(),
            contracts = contractPaths.size,
            error = outcome.error,
            metrics = runs.fold(Metrics.EMPTY) { acc, r -> acc + r.metrics },
            runs = runs,
            unscored = unscored,
            unmatched = unmatched,
            agreement = if (outcome.runs.size > 1) agreement(case.name, outcome.runs) else null,
            warnings = outcome.warnings,
        )
    }

    /** Agreement over the contracts that have a result in every repetition of one case. */
    fun agreement(caseName: String, runs: List<RunOutcome>): AgreementStats {
        val perRun = runs.map { run -> run.report?.results?.associate { it.contract.path to it.status } ?: emptyMap() }
        val order = runs.firstNotNullOfOrNull { it.report }?.results?.map { it.contract.path } ?: emptyList()
        val comparable = order.filter { path -> perRun.all { path in it } }
        val disagreements = comparable.mapNotNull { path ->
            val statuses = perRun.map { it.getValue(path) }
            if (statuses.distinct().size > 1) Disagreement(caseName, path.value, statuses) else null
        }
        val unanimous = comparable.size - disagreements.size
        return AgreementStats(runs.size, comparable.size, unanimous, rate(unanimous, comparable.size), disagreements)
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
