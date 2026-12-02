package ie.stu.arbiter.model

/**
 * Represents a chapter with its prose content and associated contracts.
 *
 * @param draftPath Path to the draft.md file
 * @param contractsPath Path to the contracts.yaml file
 * @param content The prose content of the chapter
 * @param contracts The list of contracts to verify
 */
data class Chapter(
    val draftPath: String,
    val contractsPath: String,
    val content: String,
    val contracts: List<Contract>
)
