package ie.stu.arbiter.cache

import ie.stu.arbiter.llm.LlmDescriptor
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.text.TextNormalizer
import java.security.MessageDigest

/** Builds the fingerprints that key cache entries (plan §4 VER item 4, decision 0008). */
object CacheKeys {

    /**
     * A hash of what the contract asks: its category, scope and description. The path is the entry's key, so it
     * is not part of the fingerprint; the origin (file and line) is irrelevant to the verdict and excluded.
     */
    fun contractFingerprint(contract: Contract): String {
        val scope = when (val s = contract.scope) {
            is ContractScope.Chapter -> "chapter"
            is ContractScope.Section -> "section:${s.sectionId}"
        }
        return sha256Hex(listOf(contract.category.key, scope, contract.description).joinToString(SEPARATOR))
    }

    /** `backend/model`, e.g. `ollama/gpt-oss:20b`. Backends never contain `/`, so the first `/` splits it. */
    fun llmFingerprint(descriptor: LlmDescriptor): String = "${descriptor.backend}/${descriptor.model}"

    /** The full fingerprint for [contract] verified by [descriptor] with prompt [promptVersion]. */
    fun fingerprint(contract: Contract, descriptor: LlmDescriptor, promptVersion: String): CacheFingerprint =
        CacheFingerprint(
            contract = contractFingerprint(contract),
            llm = llmFingerprint(descriptor),
            prompt = promptVersion,
        )

    private const val SEPARATOR = "\u0000"
}

/**
 * Hashes chapter or section text for cache comparisons.
 *
 * The text is normalized first (decision 0007), so edits that only change typography, case or whitespace
 * (curly vs straight quotes, `…` vs `...`, re-wrapped lines) do not invalidate cached verdicts. The normalizer's
 * class name is part of the hash, so switching normalizer implementations can never make two different texts
 * look the same; it only turns unchanged-text hits into changed-text checks.
 */
class TextHasher(private val normalizer: TextNormalizer) {
    private val scheme: String = normalizer.javaClass.name

    /** SHA-256 (hex) of [text] after normalization. */
    fun hash(text: String): String = sha256Hex(scheme + "\u0000" + normalizer.normalize(text).normalized)
}

/** SHA-256 of [text] (UTF-8) as 64 lower-case hex characters. */
fun sha256Hex(text: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    val hex = CharArray(bytes.size * 2)
    for ((i, b) in bytes.withIndex()) {
        val v = b.toInt() and 0xff
        hex[2 * i] = HEX[v ushr 4]
        hex[2 * i + 1] = HEX[v and 0x0f]
    }
    return String(hex)
}

private val HEX = "0123456789abcdef".toCharArray()
