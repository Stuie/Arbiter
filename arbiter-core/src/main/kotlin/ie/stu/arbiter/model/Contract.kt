package ie.stu.arbiter.model

import kotlinx.serialization.Serializable

/**
 * Represents a single verifiable contract requirement extracted from a contracts.yaml file.
 *
 * @param path Hierarchical path like "must_establish.protagonist.name"
 * @param description The contract requirement text that must be verified
 * @param category The top-level category this contract belongs to
 */
@Serializable
data class Contract(
    val path: ContractPath,
    val description: String,
    val category: ContractCategory
)

/**
 * The category of a contract, determining how it should be evaluated.
 */
@Serializable
enum class ContractCategory {
    /** Things that must be introduced or made clear to the reader */
    MUST_ESTABLISH,

    /** Events or beats that must happen in the chapter */
    MUST_OCCUR,

    /** Craft-level goals the prose should achieve */
    MUST_ACHIEVE,

    /** Constraints and anti-patterns to avoid */
    MUST_NOT,

    /** Expected state at chapter end for continuity tracking */
    STATE_AFTER;

    companion object {
        fun fromYamlKey(key: String): ContractCategory = when (key) {
            "must_establish" -> MUST_ESTABLISH
            "must_occur" -> MUST_OCCUR
            "must_achieve" -> MUST_ACHIEVE
            "must_not" -> MUST_NOT
            "state_after" -> STATE_AFTER
            else -> MUST_ACHIEVE // Default fallback for unknown categories
        }
    }
}

/**
 * Represents the dot-separated path to a contract in the YAML hierarchy.
 * For example: "must_establish.protagonist.name" or "must_occur[0]"
 */
@Serializable
@JvmInline
value class ContractPath(val value: String) {
    val segments: List<String> get() = value.split(".")
    val leaf: String get() = segments.last()

    override fun toString(): String = value
}
