package ie.stu.arbiter.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests for model serialization round-trips.
 * Ensures models can be serialized to JSON and deserialized back to equivalent objects.
 */
class ModelSerializationTest {

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    // --- Contract tests ---

    @Test
    fun `Contract serializes and deserializes correctly`() {
        val original = Contract(
            path = ContractPath("must_establish.protagonist.name"),
            description = "Character's name introduced",
            category = ContractCategory.MUST_ESTABLISH
        )

        val serialized = json.encodeToString(original)
        val deserialized = json.decodeFromString<Contract>(serialized)

        assertEquals(original, deserialized)
    }

    @Test
    fun `Contract with all categories serializes correctly`() {
        val categories = ContractCategory.entries

        categories.forEach { category ->
            val original = Contract(
                path = ContractPath("test.${category.name.lowercase()}"),
                description = "Test for $category",
                category = category
            )

            val serialized = json.encodeToString(original)
            val deserialized = json.decodeFromString<Contract>(serialized)

            assertEquals(original.category, deserialized.category)
        }
    }

    // --- ContractPath tests ---

    @Test
    fun `ContractPath serializes as string value`() {
        val path = ContractPath("must_establish.protagonist.name")
        val serialized = json.encodeToString(path)

        // Inline value class should serialize as just the string value
        assertEquals("\"must_establish.protagonist.name\"", serialized)
    }

    @Test
    fun `ContractPath deserializes from string`() {
        val serialized = "\"must_occur[0]\""
        val deserialized = json.decodeFromString<ContractPath>(serialized)

        assertEquals("must_occur[0]", deserialized.value)
    }

    // --- VerificationResult tests ---

    @Test
    fun `VerificationResult with all fields serializes correctly`() {
        val original = VerificationResult(
            contract = Contract(
                path = ContractPath("must_establish.world.detail"),
                description = "Worldbuilding element",
                category = ContractCategory.MUST_ESTABLISH
            ),
            status = VerificationStatus.SATISFIED,
            confidence = Confidence.HIGH,
            evidence = "The city gleamed in the morning light",
            note = "Clear visual description"
        )

        val serialized = json.encodeToString(original)
        val deserialized = json.decodeFromString<VerificationResult>(serialized)

        assertEquals(original, deserialized)
    }

    @Test
    fun `VerificationResult with null fields serializes correctly`() {
        val original = VerificationResult(
            contract = Contract(
                path = ContractPath("must_achieve.hook"),
                description = "First line earns the second",
                category = ContractCategory.MUST_ACHIEVE
            ),
            status = VerificationStatus.NOT_FOUND,
            confidence = Confidence.LOW,
            evidence = null,
            note = null
        )

        val serialized = json.encodeToString(original)
        val deserialized = json.decodeFromString<VerificationResult>(serialized)

        assertEquals(original, deserialized)
        assertEquals(null, deserialized.evidence)
        assertEquals(null, deserialized.note)
    }

    @Test
    fun `VerificationResult with all statuses serializes correctly`() {
        val statuses = VerificationStatus.entries
        val contract = Contract(
            path = ContractPath("test"),
            description = "test",
            category = ContractCategory.MUST_ACHIEVE
        )

        statuses.forEach { status ->
            val original = VerificationResult(
                contract = contract,
                status = status,
                confidence = Confidence.MEDIUM,
                evidence = null,
                note = null
            )

            val serialized = json.encodeToString(original)
            val deserialized = json.decodeFromString<VerificationResult>(serialized)

            assertEquals(status, deserialized.status)
        }
    }

    @Test
    fun `VerificationResult with all confidence levels serializes correctly`() {
        val confidences = Confidence.entries
        val contract = Contract(
            path = ContractPath("test"),
            description = "test",
            category = ContractCategory.MUST_ACHIEVE
        )

        confidences.forEach { confidence ->
            val original = VerificationResult(
                contract = contract,
                status = VerificationStatus.PARTIAL,
                confidence = confidence,
                evidence = null,
                note = null
            )

            val serialized = json.encodeToString(original)
            val deserialized = json.decodeFromString<VerificationResult>(serialized)

            assertEquals(confidence, deserialized.confidence)
        }
    }

    // --- VerificationSummary tests ---

    @Test
    fun `VerificationSummary serializes correctly`() {
        val original = VerificationSummary(
            total = 15,
            satisfied = 10,
            partial = 3,
            notFound = 1,
            violated = 1
        )

        val serialized = json.encodeToString(original)
        val deserialized = json.decodeFromString<VerificationSummary>(serialized)

        assertEquals(original, deserialized)
    }

    @Test
    fun `VerificationSummary with zeros serializes correctly`() {
        val original = VerificationSummary(
            total = 0,
            satisfied = 0,
            partial = 0,
            notFound = 0,
            violated = 0
        )

        val serialized = json.encodeToString(original)
        val deserialized = json.decodeFromString<VerificationSummary>(serialized)

        assertEquals(original, deserialized)
    }

    // --- ChapterVerificationReport tests ---

    @Test
    fun `ChapterVerificationReport serializes correctly`() {
        val original = createFullReport()

        val serialized = json.encodeToString(original)
        val deserialized = json.decodeFromString<ChapterVerificationReport>(serialized)

        assertEquals(original.draftPath, deserialized.draftPath)
        assertEquals(original.contractsPath, deserialized.contractsPath)
        assertEquals(original.results.size, deserialized.results.size)
        assertEquals(original.summary, deserialized.summary)
    }

    @Test
    fun `ChapterVerificationReport with empty results serializes correctly`() {
        val original = ChapterVerificationReport(
            draftPath = "empty.md",
            contractsPath = "empty.yaml",
            results = emptyList(),
            summary = VerificationSummary(0, 0, 0, 0, 0)
        )

        val serialized = json.encodeToString(original)
        val deserialized = json.decodeFromString<ChapterVerificationReport>(serialized)

        assertEquals(original, deserialized)
        assertEquals(0, deserialized.results.size)
    }

    @Test
    fun `ChapterVerificationReport preserves result order`() {
        val results = listOf(
            createResult("first", VerificationStatus.SATISFIED),
            createResult("second", VerificationStatus.PARTIAL),
            createResult("third", VerificationStatus.NOT_FOUND)
        )

        val original = ChapterVerificationReport(
            draftPath = "test.md",
            contractsPath = "test.yaml",
            results = results,
            summary = VerificationSummary.fromResults(results)
        )

        val serialized = json.encodeToString(original)
        val deserialized = json.decodeFromString<ChapterVerificationReport>(serialized)

        assertEquals("first", deserialized.results[0].contract.path.value)
        assertEquals("second", deserialized.results[1].contract.path.value)
        assertEquals("third", deserialized.results[2].contract.path.value)
    }

    @Test
    fun `special characters in paths and descriptions serialize correctly`() {
        val original = Contract(
            path = ContractPath("must_establish.character[0].trait"),
            description = """Quote: "He said, 'Hello!'" with tabs	and newlines
""",
            category = ContractCategory.MUST_ESTABLISH
        )

        val serialized = json.encodeToString(original)
        val deserialized = json.decodeFromString<Contract>(serialized)

        assertEquals(original.path, deserialized.path)
        assertEquals(original.description, deserialized.description)
    }

    private fun createResult(path: String, status: VerificationStatus): VerificationResult {
        return VerificationResult(
            contract = Contract(
                path = ContractPath(path),
                description = "Description for $path",
                category = ContractCategory.MUST_ACHIEVE
            ),
            status = status,
            confidence = Confidence.MEDIUM,
            evidence = if (status != VerificationStatus.NOT_FOUND) "Some evidence" else null,
            note = null
        )
    }

    private fun createFullReport(): ChapterVerificationReport {
        val results = listOf(
            VerificationResult(
                contract = Contract(
                    path = ContractPath("must_establish.protagonist.name"),
                    description = "Character's name introduced",
                    category = ContractCategory.MUST_ESTABLISH
                ),
                status = VerificationStatus.SATISFIED,
                confidence = Confidence.HIGH,
                evidence = "Renick Val wiped the sweat",
                note = null
            ),
            VerificationResult(
                contract = Contract(
                    path = ContractPath("must_occur[0]"),
                    description = "First event happens",
                    category = ContractCategory.MUST_OCCUR
                ),
                status = VerificationStatus.PARTIAL,
                confidence = Confidence.MEDIUM,
                evidence = "Something occurred",
                note = "Implied but not explicit"
            ),
            VerificationResult(
                contract = Contract(
                    path = ContractPath("must_not.exposition_dump"),
                    description = "No exposition dumps",
                    category = ContractCategory.MUST_NOT
                ),
                status = VerificationStatus.SATISFIED,
                confidence = Confidence.HIGH,
                evidence = null,
                note = "No exposition found"
            )
        )

        return ChapterVerificationReport(
            draftPath = "chapters/01/draft.md",
            contractsPath = "chapters/01/contracts.yaml",
            results = results,
            summary = VerificationSummary.fromResults(results)
        )
    }
}
