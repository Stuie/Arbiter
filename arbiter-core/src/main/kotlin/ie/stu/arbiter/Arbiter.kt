package ie.stu.arbiter

import ie.stu.arbiter.cache.CacheManager
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.llm.OllamaClient
import ie.stu.arbiter.model.Chapter
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.parser.ContractParser
import ie.stu.arbiter.verifier.CachedVerificationReport
import ie.stu.arbiter.verifier.CachedVerifier
import ie.stu.arbiter.verifier.Verifier
import kotlinx.coroutines.flow.Flow
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * Main entry point for the Arbiter library.
 *
 * Provides suspend functions for verifying prose chapters against narrative contracts
 * using a local LLM backend.
 *
 * @param llmClient The LLM client to use for verification
 * @param config Optional configuration settings
 */
class Arbiter(
    private val llmClient: LlmClient,
    private val config: ArbiterConfig = ArbiterConfig()
) {
    private val verifier = Verifier(llmClient)
    private val cachedVerifier = CachedVerifier(llmClient, CacheManager())

    /**
     * Verify a single contract against the prose content.
     *
     * @param prose The prose text to analyze
     * @param contract The contract to verify
     * @return The verification result
     */
    suspend fun verifyContract(prose: String, contract: Contract): VerificationResult {
        return verifier.verifyContract(prose, contract)
    }

    /**
     * Verify all contracts for a chapter, streaming results as they complete.
     *
     * @param chapter The chapter to verify
     * @return A Flow of VerificationResults
     */
    fun verifyChapter(chapter: Chapter): Flow<VerificationResult> {
        return verifier.verifyChapter(chapter)
    }

    /**
     * Verify all contracts for a chapter and return a complete report.
     *
     * @param chapter The chapter to verify
     * @return A complete ChapterVerificationReport
     */
    suspend fun verifyChapterComplete(chapter: Chapter): ChapterVerificationReport {
        return verifier.verifyChapterComplete(chapter)
    }

    /**
     * Parse a YAML contracts file and return the list of contracts.
     *
     * @param yamlContent The raw YAML content
     * @return A list of Contract objects
     */
    fun parseContracts(yamlContent: String): List<Contract> {
        return ContractParser.parse(yamlContent)
    }

    /**
     * Load and verify a chapter from file paths (no caching).
     *
     * @param draftPath Path to the draft.md file
     * @param contractsPath Path to the contracts.yaml file
     * @return A complete ChapterVerificationReport
     */
    suspend fun verifyFromPaths(draftPath: String, contractsPath: String): ChapterVerificationReport {
        val prose = readFile(draftPath)
        val contractsYaml = readFile(contractsPath)
        val contracts = parseContracts(contractsYaml)

        val chapter = Chapter(
            draftPath = draftPath,
            contractsPath = contractsPath,
            content = prose,
            contracts = contracts
        )

        return verifyChapterComplete(chapter)
    }

    /**
     * Load and verify a chapter from file paths, using cached results where valid.
     *
     * This is the recommended method for incremental verification during writing.
     * Only contracts whose evidence no longer exists in the prose, or whose
     * contract description has changed, will be re-verified.
     *
     * @param draftPath Path to the draft.md file
     * @param contractsPath Path to the contracts.yaml file
     * @return A CachedVerificationReport with cache statistics
     */
    suspend fun verifyFromPathsCached(draftPath: String, contractsPath: String): CachedVerificationReport {
        val prose = readFile(draftPath)
        val contractsYaml = readFile(contractsPath)
        val contracts = parseContracts(contractsYaml)

        val chapter = Chapter(
            draftPath = draftPath,
            contractsPath = contractsPath,
            content = prose,
            contracts = contracts
        )

        return cachedVerifier.verifyChapterComplete(chapter, contractsPath)
    }

    /**
     * Check if the LLM backend is available.
     *
     * @return true if the LLM is reachable, false otherwise
     */
    suspend fun isLlmAvailable(): Boolean {
        return llmClient.isAvailable()
    }

    /**
     * Close resources held by the Arbiter instance.
     */
    suspend fun close() {
        llmClient.close()
    }

    private fun readFile(path: String): String {
        return try {
            Path.of(path).readText()
        } catch (e: Exception) {
            throw FileReadException(path, e)
        }
    }

    companion object {
        /**
         * Create an Arbiter instance with default Ollama configuration.
         *
         * @param baseUrl The Ollama base URL (default: http://127.0.0.1:11434)
         * @param model The model to use (default: gpt-oss:20b)
         * @return A configured Arbiter instance
         */
        fun withOllama(
            baseUrl: String = "http://127.0.0.1:11434",
            model: String = "gpt-oss:20b"
        ): Arbiter {
            val client = OllamaClient(baseUrl = baseUrl, model = model)
            return Arbiter(client)
        }
    }
}

/**
 * Configuration for the Arbiter instance.
 *
 * @param maxConcurrentVerifications Maximum number of concurrent LLM requests (for future use)
 * @param timeoutMillis Timeout for LLM requests in milliseconds
 */
data class ArbiterConfig(
    val maxConcurrentVerifications: Int = 3,
    val timeoutMillis: Long = 120_000
)
