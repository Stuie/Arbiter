package ie.stu.arbiter.verifier

import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.model.Chapter
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Core verification engine that orchestrates contract verification.
 *
 * @param llmClient The LLM client to use for verification
 */
class Verifier(private val llmClient: LlmClient) {

    /**
     * Verify a single contract against prose content.
     *
     * @param prose The prose content to analyze
     * @param contract The contract to verify
     * @return The verification result
     */
    suspend fun verifyContract(prose: String, contract: Contract): VerificationResult {
        val prompt = PromptBuilder.buildVerificationPrompt(prose, contract)
        val response = llmClient.generate(prompt)
        return ResponseParser.parse(response, contract)
    }

    /**
     * Verify all contracts for a chapter, emitting results as they complete.
     *
     * @param chapter The chapter to verify
     * @return A Flow of VerificationResults
     */
    fun verifyChapter(chapter: Chapter): Flow<VerificationResult> = flow {
        for (contract in chapter.contracts) {
            val result = verifyContract(chapter.content, contract)
            emit(result)
        }
    }

    /**
     * Verify all contracts for a chapter and return a complete report.
     *
     * @param chapter The chapter to verify
     * @return A complete ChapterVerificationReport
     */
    suspend fun verifyChapterComplete(chapter: Chapter): ChapterVerificationReport {
        val results = mutableListOf<VerificationResult>()

        for (contract in chapter.contracts) {
            val result = verifyContract(chapter.content, contract)
            results.add(result)
        }

        return ChapterVerificationReport(
            draftPath = chapter.draftPath,
            contractsPath = chapter.contractsPath,
            results = results,
            summary = VerificationSummary.fromResults(results)
        )
    }
}
