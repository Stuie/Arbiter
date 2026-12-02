package ie.stu.arbiter.eval

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.contracts.ContractSource
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.ManuscriptSource
import ie.stu.arbiter.ingest.WatchTarget
import ie.stu.arbiter.isBackendUnavailable
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.RunStats
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationSummary
import ie.stu.arbiter.project.ProjectConfig
import ie.stu.arbiter.project.SourceConfig
import ie.stu.arbiter.project.SourceType
import ie.stu.arbiter.verifier.ChapterVerifier
import ie.stu.arbiter.verifier.VerificationEvent
import ie.stu.arbiter.verifier.VerifyOptions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.nio.file.Files
import java.nio.file.Path

/** Builders for eval tests. */
internal object EvalFixtures {

    /** An in-memory case whose project config points at a (non-existent) `chapter.md`. */
    fun case(
        name: String = "case-a",
        vararg expected: ExpectedVerdict,
        chapter: String? = null,
        tags: List<String> = emptyList(),
    ): EvalCase = EvalCase(
        name = name,
        dir = Path.of("build", "eval-test", name).toAbsolutePath().normalize(),
        manifest = CaseManifest(name = name, title = "Title of $name", tags = tags, chapter = chapter),
        config = ProjectConfig(SourceConfig(SourceType.FILE, "chapter.md")),
        expected = expected.toList(),
    )

    /** An expected verdict for [path] accepting [statuses] (the first is preferred). */
    fun expect(path: String, vararg statuses: VerificationStatus, tags: List<String> = emptyList()): ExpectedVerdict =
        ExpectedVerdict(ContractPath(path), statuses.toList(), tags = tags)
}

/** A manuscript with fixed chapters, and a contract source with a fixed set, for runner tests. */
internal class MemorySources(
    private val chapters: List<ManuscriptChapter>,
    private val contracts: ContractSet,
) : CaseSourceFactory {
    var created = 0
        private set

    override fun create(case: EvalCase): CaseSources {
        created++
        return CaseSources(
            manuscript = object : ManuscriptSource {
                override val description = "memory: ${case.name}"
                override fun chapters() = chapters.map { it.ref }
                override fun load(chapterId: String) = chapters.first { it.ref.id == chapterId }
                override fun watchTargets() = emptyList<WatchTarget>()
                override fun affectedChapters(changedFile: Path) = emptySet<String>()
            },
            contracts = object : ContractSource {
                override fun contractsFor(chapter: ManuscriptChapter) = contracts
                override fun watchTargets() = emptyList<WatchTarget>()
                override fun lint(chapters: List<ChapterRef>) = emptyList<ContractWarning>()
            },
        )
    }
}

/**
 * A [ChapterVerifier] that answers every contract with [answer] (called with the contract and the 1-based
 * collection count, so repetitions can differ), following the event contract of [ChapterVerifier.verify].
 */
internal class ScriptedVerifier(
    private val durationMs: Long = 100,
    private val answer: (Contract, Int) -> VerificationResult,
) : ChapterVerifier {
    var runs = 0
        private set

    override fun verify(chapter: ManuscriptChapter, contracts: ContractSet, options: VerifyOptions): Flow<VerificationEvent> =
        flow {
            val run = ++runs
            emit(VerificationEvent.Started(chapter.ref, contracts.contracts.size))
            val results = contracts.contracts.mapIndexed { i, contract ->
                answer(contract, run).also {
                    emit(VerificationEvent.ContractVerified(chapter.ref, it, i + 1, contracts.contracts.size))
                }
            }
            emit(VerificationEvent.Completed(chapter.ref, chapterReport(chapter, contracts, results, durationMs, llmCalls = results.size)))
        }

    companion object {
        /** A result with [status] and HIGH confidence. */
        fun result(contract: Contract, status: VerificationStatus, evidence: List<Evidence> = emptyList()) =
            if (status == VerificationStatus.ERROR) {
                VerificationResult.error(contract, "scripted error")
            } else {
                VerificationResult(contract, status, Confidence.HIGH, evidence)
            }
    }
}

/**
 * A minimal verifier that asks an [LlmClient] (a `FakeLlmClient` in tests) one question per contract and reads
 * the reply text as a status name. It exists to drive the eval runner through an LLM client without depending
 * on a particular verifier's prompt format; it follows the event and error contract of [ChapterVerifier.verify].
 */
internal class OneLineLlmVerifier(private val llm: LlmClient) : ChapterVerifier {
    override fun verify(chapter: ManuscriptChapter, contracts: ContractSet, options: VerifyOptions): Flow<VerificationEvent> =
        flow {
            val ref = chapter.ref
            emit(VerificationEvent.Started(ref, contracts.contracts.size))
            val results = mutableListOf<VerificationResult>()
            var calls = 0
            var promptTokens: Long? = null
            var outputTokens: Long? = null
            fun report() = chapterReport(chapter, contracts, results, 10L * results.size, calls, promptTokens, outputTokens, llm)
            for (contract in contracts.contracts) {
                emit(VerificationEvent.BatchStarted(ref, listOf(contract.path)))
                calls++
                val result = try {
                    val reply = llm.complete(LlmRequest(system = null, user = "contract ${contract.path}", options = options.llmOptions))
                    reply.promptTokens?.let { promptTokens = (promptTokens ?: 0L) + it }
                    reply.outputTokens?.let { outputTokens = (outputTokens ?: 0L) + it }
                    val status = ExpectedVerdictsParser.parseStatus(reply.text)
                    if (status == null) VerificationResult.error(contract, "unparseable reply '${reply.text}'")
                    else ScriptedVerifier.result(contract, status)
                } catch (e: ArbiterException) {
                    if (e.isBackendUnavailable) {
                        emit(VerificationEvent.Failed(ref, e, if (results.isEmpty()) null else report()))
                        return@flow
                    }
                    VerificationResult.error(contract, e.message ?: "error")
                }
                results += result
                emit(VerificationEvent.ContractVerified(ref, result, results.size, contracts.contracts.size))
            }
            emit(VerificationEvent.Completed(ref, report()))
        }
}

/** A chapter report over [results] with the given stats. */
internal fun chapterReport(
    chapter: ManuscriptChapter,
    contracts: ContractSet,
    results: List<VerificationResult>,
    durationMs: Long,
    llmCalls: Int,
    promptTokens: Long? = null,
    outputTokens: Long? = null,
    llm: LlmClient? = null,
): ChapterVerificationReport = ChapterVerificationReport(
    chapter = chapter.ref,
    source = chapter.sourceDescription,
    contractSources = contracts.sources,
    results = results.toList(),
    summary = VerificationSummary.fromResults(results),
    stats = RunStats(
        cacheHits = 0,
        cacheMisses = results.size,
        llmCalls = llmCalls,
        promptTokens = promptTokens,
        outputTokens = outputTokens,
        durationMs = durationMs,
        backend = llm?.descriptor?.backend ?: "scripted",
        model = llm?.descriptor?.model ?: "scripted-model",
        promptVersion = "test",
    ),
)

/** Locates the repository's eval corpus by walking up from the working directory. */
internal object CorpusLocation {
    val corpusDir: Path by lazy {
        var dir: Path? = Path.of("").toAbsolutePath()
        while (dir != null) {
            val candidate = dir.resolve(EvalCorpus.DEFAULT_CORPUS_DIR)
            if (Files.isDirectory(candidate)) return@lazy candidate
            dir = dir.parent
        }
        error("Cannot find ${EvalCorpus.DEFAULT_CORPUS_DIR} above ${Path.of("").toAbsolutePath()}")
    }
}
