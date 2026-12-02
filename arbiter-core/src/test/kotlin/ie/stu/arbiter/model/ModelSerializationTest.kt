package ie.stu.arbiter.model

import ie.stu.arbiter.ingest.ChapterKind
import ie.stu.arbiter.ingest.ChapterRef
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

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
        assertEquals(ContractScope.Chapter, deserialized.scope)
    }

    @Test
    fun `Contract with all categories serializes correctly`() {
        ContractCategory.entries.forEach { category ->
            val original = Contract(
                path = ContractPath("test.${category.key}"),
                description = "Test for $category",
                category = category
            )

            val deserialized = json.decodeFromString<Contract>(json.encodeToString(original))

            assertEquals(original.category, deserialized.category)
        }
    }

    @Test
    fun `section scope and origin round-trip with a type discriminator`() {
        val original = Contract(
            path = ContractPath("outline.sec-ab12"),
            description = "Renick realises the letter is forged",
            category = ContractCategory.OUTLINE,
            scope = ContractScope.Section("sec-ab12"),
            origin = ContractOrigin(ContractFormat.OUTLINE_CARD, file = "book.json", line = null),
        )

        val serialized = json.encodeToString(original)
        val deserialized = json.decodeFromString<Contract>(serialized)

        assertEquals(original, deserialized)
        val scope = json.parseToJsonElement(serialized).jsonObject["scope"]!!.jsonObject
        assertEquals("section", scope["type"]!!.jsonPrimitive.content)
        assertEquals("sec-ab12", scope["sectionId"]!!.jsonPrimitive.content)
    }

    @Test
    fun `chapter scope serializes as its type only`() {
        val serialized = Json.encodeToString<ContractScope>(ContractScope.Chapter)
        assertEquals("""{"type":"chapter"}""", serialized)
        assertEquals(ContractScope.Chapter, Json.decodeFromString<ContractScope>(serialized))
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
        val deserialized = json.decodeFromString<ContractPath>("\"must_occur[0]\"")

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
            evidence = listOf(
                Evidence.located("The city gleamed in the morning light", TextSpan(10, 47)),
                Evidence.unverified("a paraphrase the model made up"),
            ),
            note = "Clear visual description",
            fromCache = true,
            durationMs = 1234,
        )

        val deserialized = json.decodeFromString<VerificationResult>(json.encodeToString(original))

        assertEquals(original, deserialized)
    }

    @Test
    fun `VerificationResult with defaults serializes correctly`() {
        val original = VerificationResult(
            contract = Contract(
                path = ContractPath("must_achieve.hook"),
                description = "First line earns the second",
                category = ContractCategory.MUST_ACHIEVE
            ),
            status = VerificationStatus.NOT_FOUND,
            confidence = Confidence.LOW,
        )

        val deserialized = json.decodeFromString<VerificationResult>(json.encodeToString(original))

        assertEquals(original, deserialized)
        assertTrue(deserialized.evidence.isEmpty())
        assertEquals(null, deserialized.note)
        assertEquals(null, deserialized.error)
    }

    @Test
    fun `ERROR result carries its explanation`() {
        val contract = Contract(ContractPath("must_occur[0]"), "Something happens", ContractCategory.MUST_OCCUR)
        val original = VerificationResult.error(contract, "The model's reply was not valid JSON", durationMs = 50)

        val deserialized = json.decodeFromString<VerificationResult>(json.encodeToString(original))

        assertEquals(VerificationStatus.ERROR, deserialized.status)
        assertEquals(Confidence.LOW, deserialized.confidence)
        assertEquals("The model's reply was not valid JSON", deserialized.error)
        assertEquals(original, deserialized)
    }

    @Test
    fun `VerificationResult with all statuses serializes correctly`() {
        val contract = Contract(path = ContractPath("test"), description = "test", category = ContractCategory.MUST_ACHIEVE)

        VerificationStatus.entries.forEach { status ->
            val original = VerificationResult(contract = contract, status = status, confidence = Confidence.MEDIUM)

            val deserialized = json.decodeFromString<VerificationResult>(json.encodeToString(original))

            assertEquals(status, deserialized.status)
        }
    }

    @Test
    fun `VerificationResult with all confidence levels serializes correctly`() {
        val contract = Contract(path = ContractPath("test"), description = "test", category = ContractCategory.MUST_ACHIEVE)

        Confidence.entries.forEach { confidence ->
            val original = VerificationResult(contract = contract, status = VerificationStatus.PARTIAL, confidence = confidence)

            val deserialized = json.decodeFromString<VerificationResult>(json.encodeToString(original))

            assertEquals(confidence, deserialized.confidence)
        }
    }

    // --- VerificationSummary tests ---

    @Test
    fun `VerificationSummary serializes correctly`() {
        val original = VerificationSummary(total = 16, satisfied = 10, partial = 3, notFound = 1, violated = 1, errors = 1)

        val deserialized = json.decodeFromString<VerificationSummary>(json.encodeToString(original))

        assertEquals(original, deserialized)
    }

    @Test
    fun `VerificationSummary does not serialize derived problems count`() {
        val serialized = Json.encodeToString(VerificationSummary(2, 1, 1, 0, 0, 0))
        assertTrue("problems" !in serialized, serialized)
    }

    // --- ChapterVerificationReport tests ---

    @Test
    fun `ChapterVerificationReport serializes correctly`() {
        val original = createFullReport()

        val serialized = json.encodeToString(original)
        val deserialized = json.decodeFromString<ChapterVerificationReport>(serialized)

        assertEquals(original, deserialized)
        assertEquals(2, deserialized.schemaVersion)
    }

    @Test
    fun `ChapterVerificationReport with empty results serializes correctly`() {
        val original = createFullReport().copy(results = emptyList(), summary = VerificationSummary.fromResults(emptyList()))

        val deserialized = json.decodeFromString<ChapterVerificationReport>(json.encodeToString(original))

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
        val original = createFullReport().copy(results = results, summary = VerificationSummary.fromResults(results))

        val deserialized = json.decodeFromString<ChapterVerificationReport>(json.encodeToString(original))

        assertEquals(listOf("first", "second", "third"), deserialized.results.map { it.contract.path.value })
    }

    @Test
    fun `special characters in paths and descriptions serialize correctly`() {
        val original = Contract(
            path = ContractPath("must_establish.character[0].trait"),
            description = "Quote: \"He said, 'Hello!'\" with tabs\tand newlines\n",
            category = ContractCategory.MUST_ESTABLISH
        )

        val deserialized = json.decodeFromString<Contract>(json.encodeToString(original))

        assertEquals(original.path, deserialized.path)
        assertEquals(original.description, deserialized.description)
    }

    // --- Evidence and TextSpan invariants ---

    @Test
    fun `evidence is verified exactly when it has a span`() {
        assertFailsWith<IllegalArgumentException> { Evidence("q", verified = true, span = null) }
        assertFailsWith<IllegalArgumentException> { Evidence("q", verified = false, span = TextSpan(0, 1)) }
        assertTrue(Evidence.located("q", TextSpan(0, 1)).verified)
        assertEquals(null, Evidence.unverified("q").span)
    }

    @Test
    fun `text spans are half-open and validated`() {
        val span = TextSpan(2, 5)
        assertEquals(3, span.length)
        assertEquals("llo", span.substringOf("hello world"))
        assertTrue(TextSpan(3, 4) in span)
        assertTrue(TextSpan(4, 4).isEmpty())
        assertFailsWith<IllegalArgumentException> { TextSpan(-1, 2) }
        assertFailsWith<IllegalArgumentException> { TextSpan(3, 2) }
    }

    private fun createResult(path: String, status: VerificationStatus): VerificationResult = VerificationResult(
        contract = Contract(
            path = ContractPath(path),
            description = "Description for $path",
            category = ContractCategory.MUST_ACHIEVE
        ),
        status = status,
        confidence = Confidence.MEDIUM,
        evidence = if (status != VerificationStatus.NOT_FOUND) listOf(Evidence.unverified("Some evidence")) else emptyList(),
    )

    private fun createFullReport(): ChapterVerificationReport {
        val results = listOf(
            VerificationResult(
                contract = Contract(
                    path = ContractPath("must_establish.protagonist.name"),
                    description = "Character's name introduced",
                    category = ContractCategory.MUST_ESTABLISH,
                    origin = ContractOrigin(ContractFormat.YAML, "chapters/01/contracts.yaml", 3),
                ),
                status = VerificationStatus.SATISFIED,
                confidence = Confidence.HIGH,
                evidence = listOf(Evidence.located("Renick Val wiped the sweat", TextSpan(0, 26))),
            ),
            VerificationResult(
                contract = Contract(
                    path = ContractPath("must_occur[0]"),
                    description = "First event happens",
                    category = ContractCategory.MUST_OCCUR
                ),
                status = VerificationStatus.PARTIAL,
                confidence = Confidence.MEDIUM,
                evidence = listOf(Evidence.unverified("Something occurred")),
                note = "Implied but not explicit",
                fromCache = true,
            ),
            VerificationResult(
                contract = Contract(
                    path = ContractPath("must_not.exposition_dump"),
                    description = "No exposition dumps",
                    category = ContractCategory.MUST_NOT
                ),
                status = VerificationStatus.SATISFIED,
                confidence = Confidence.HIGH,
                note = "No exposition found",
            ),
            VerificationResult.error(
                Contract(ContractPath("state_after.renick.location"), "On the north road", ContractCategory.STATE_AFTER),
                "The model's reply was cut off",
            ),
        )

        return ChapterVerificationReport(
            chapter = ChapterRef(id = "ch-musykuvn-8x5a", title = "The Road North", order = 2, kind = ChapterKind.CHAPTER),
            source = "neo: My Novel (C:/library/book-abc)",
            contractSources = listOf("contracts/ch02.yaml", "neo outline cards"),
            results = results,
            summary = VerificationSummary.fromResults(results),
            stats = RunStats(
                cacheHits = 1, cacheMisses = 3, llmCalls = 2, promptTokens = 9000, outputTokens = 700,
                durationMs = 42_000, backend = "ollama", model = "gpt-oss:20b", promptVersion = "2",
            ),
            warnings = listOf("1 placeholder left in this chapter"),
        )
    }
}
