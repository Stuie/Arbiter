package ie.stu.arbiter.verifier

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.isBackendUnavailable
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.RunStats
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationSummary
import ie.stu.arbiter.text.QuoteLocator
import ie.stu.arbiter.text.SimpleQuoteLocator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.time.TimeSource

/**
 * Phase 1 stand-in [ChapterVerifier] (replaced by VER's `DefaultChapterVerifier`).
 *
 * Always uses the SINGLE strategy with the v1 prompt, regardless of [VerifyOptions.strategy]; has no cache
 * ([VerifyOptions.useCache] is ignored). Section-scoped contracts are judged against the section's text.
 * Evidence quotes are located in the chapter text with [quoteLocator]. Follows the event and error contract of
 * [ChapterVerifier.verify].
 *
 * @param llm the model client.
 * @param quoteLocator locates evidence quotes in the chapter text.
 */
class SimpleChapterVerifier(
    private val llm: LlmClient,
    private val quoteLocator: QuoteLocator = SimpleQuoteLocator(),
) : ChapterVerifier {

    override fun verify(
        chapter: ManuscriptChapter,
        contracts: ContractSet,
        options: VerifyOptions,
    ): Flow<VerificationEvent> = flow {
        val runStart = TimeSource.Monotonic.markNow()
        val ref = chapter.ref
        val total = contracts.contracts.size
        val results = ArrayList<VerificationResult>(total)
        val warnings = chapter.warnings + contracts.warnings.map { it.render() }
        var llmCalls = 0
        var promptTokens: Long? = null
        var outputTokens: Long? = null

        fun report() = ChapterVerificationReport(
            chapter = ref,
            source = chapter.sourceDescription,
            contractSources = contracts.sources,
            results = results.toList(),
            summary = VerificationSummary.fromResults(results),
            stats = RunStats(
                cacheHits = 0,
                cacheMisses = total,
                llmCalls = llmCalls,
                promptTokens = promptTokens,
                outputTokens = outputTokens,
                durationMs = runStart.elapsedNow().inWholeMilliseconds,
                backend = llm.descriptor.backend,
                model = llm.descriptor.model,
                promptVersion = PROMPT_VERSION,
            ),
            warnings = warnings,
        )

        emit(VerificationEvent.Started(ref, total))
        val llmOptions = options.llmOptions.copy(reasoning = if (options.reasoningOff) null else options.reasoning)

        for (contract in contracts.contracts) {
            val scope = contract.scope
            val text = when (scope) {
                is ContractScope.Chapter -> chapter.text
                is ContractScope.Section -> chapter.section(scope.sectionId)?.span?.substringOf(chapter.text)
            }
            val result = if (text == null) {
                VerificationResult.error(contract, "This chapter has no section '${(scope as ContractScope.Section).sectionId}'")
            } else {
                emit(VerificationEvent.BatchStarted(ref, listOf(contract.path)))
                val callStart = TimeSource.Monotonic.markNow()
                llmCalls++
                try {
                    val response = llm.complete(
                        LlmRequest(system = null, user = PromptBuilder.buildVerificationPrompt(text, contract), options = llmOptions)
                    )
                    response.promptTokens?.let { promptTokens = (promptTokens ?: 0L) + it }
                    response.outputTokens?.let { outputTokens = (outputTokens ?: 0L) + it }
                    val parsed = ResponseParser.parse(response.text, contract)
                    parsed.copy(
                        evidence = parsed.evidence.map { locate(it, chapter.text) },
                        durationMs = callStart.elapsedNow().inWholeMilliseconds,
                    )
                } catch (e: ArbiterException) {
                    if (e.isBackendUnavailable) {
                        emit(VerificationEvent.Failed(ref, e, if (results.isEmpty()) null else report()))
                        return@flow
                    }
                    VerificationResult.error(
                        contract,
                        e.message ?: e::class.simpleName ?: "LLM error",
                        callStart.elapsedNow().inWholeMilliseconds,
                    )
                }
            }
            results += result
            emit(VerificationEvent.ContractVerified(ref, result, results.size, total))
        }

        emit(VerificationEvent.Completed(ref, report()))
    }

    private fun locate(evidence: Evidence, text: String): Evidence {
        val span = quoteLocator.locate(evidence.quote, text) ?: return Evidence.unverified(evidence.quote)
        return Evidence.located(evidence.quote, span)
    }

    companion object {
        /** Prompt version reported in [RunStats.promptVersion] for the v1 prompt. */
        const val PROMPT_VERSION: String = "v1-legacy"
    }
}
