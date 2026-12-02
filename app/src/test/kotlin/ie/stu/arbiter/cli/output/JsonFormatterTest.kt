package ie.stu.arbiter.cli.output

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.testing.TestReports
import ie.stu.arbiter.testing.TestReports.result
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JsonFormatterTest {

    private val formatter = JsonFormatter()
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `produces valid JSON output`() {
        val report = createSampleReport()
        val output = formatter.format(report)

        // Should be valid JSON - parse without throwing
        val parsed = json.decodeFromString<ChapterVerificationReport>(output)
        assertEquals(report.chapter, parsed.chapter)
        assertEquals(report.source, parsed.source)
    }

    @Test
    fun `output includes all report fields`() {
        val output = formatter.format(createSampleReport())
        val root = json.parseToJsonElement(output).jsonObject

        listOf("schemaVersion", "chapter", "source", "contractSources", "results", "summary", "stats", "warnings")
            .forEach { assertTrue(it in root, "missing $it") }
        assertEquals(2, root["schemaVersion"]!!.jsonPrimitive.int)
        listOf("cacheHits", "cacheMisses", "llmCalls", "durationMs", "backend", "model", "promptVersion")
            .forEach { assertTrue(it in root["stats"]!!.jsonObject, "missing stats.$it") }
    }

    @Test
    fun `serializes verification results with evidence spans`() {
        val output = formatter.format(createSampleReport())
        val result = json.parseToJsonElement(output).jsonObject["results"]!!.jsonArray[0].jsonObject

        assertEquals("SATISFIED", result["status"]!!.jsonPrimitive.content)
        assertEquals("HIGH", result["confidence"]!!.jsonPrimitive.content)
        val evidence = result["evidence"]!!.jsonArray[0].jsonObject
        assertEquals("true", evidence["verified"]!!.jsonPrimitive.content)
        assertEquals(0, evidence["span"]!!.jsonObject["start"]!!.jsonPrimitive.int)
        assertEquals(26, evidence["span"]!!.jsonObject["end"]!!.jsonPrimitive.int)
    }

    @Test
    fun `handles empty evidence and null note`() {
        val report = TestReports.report(result("test.path", VerificationStatus.NOT_FOUND, Confidence.LOW))

        val parsed = json.decodeFromString<ChapterVerificationReport>(formatter.format(report))

        assertEquals(1, parsed.results.size)
        assertTrue(parsed.results[0].evidence.isEmpty())
        assertEquals(null, parsed.results[0].note)
    }

    @Test
    fun `handles empty results list`() {
        val parsed = json.decodeFromString<ChapterVerificationReport>(formatter.format(TestReports.report()))
        assertTrue(parsed.results.isEmpty())
    }

    @Test
    fun `handles special characters in evidence`() {
        val quote = """He said, "Hello, world!" and laughed."""
        val report = TestReports.report(
            result(
                "test.special", VerificationStatus.SATISFIED,
                evidence = listOf(Evidence.unverified(quote)),
                note = "Contains quotes and special chars: \t\n",
            )
        )

        val parsed = json.decodeFromString<ChapterVerificationReport>(formatter.format(report))

        assertEquals(quote, parsed.results[0].evidence.single().quote)
    }

    @Test
    fun `output is pretty printed`() {
        val output = formatter.format(createSampleReport())

        assertTrue(output.contains("\n"))
        assertTrue(output.contains("  ")) // Indentation
    }

    @Test
    fun `round trip preserves all data`() {
        val original = createDetailedReport()
        val parsed = json.decodeFromString<ChapterVerificationReport>(formatter.format(original))

        assertEquals(original, parsed)
    }

    private fun createSampleReport(): ChapterVerificationReport = TestReports.report(
        result(
            "must_establish.protagonist.name", VerificationStatus.SATISFIED,
            evidence = listOf(Evidence.located("Renick Val wiped the sweat", TextSpan(0, 26))),
        ),
        chapter = ChapterRef("ch-01", "The Tavern", 1),
        source = "file: chapters/01/draft.md",
        contractSources = listOf("chapters/01/contracts.yaml"),
    )

    private fun createDetailedReport(): ChapterVerificationReport = TestReports.report(
        result(
            "must_establish.protagonist.name", VerificationStatus.SATISFIED,
            evidence = listOf(Evidence.located("The protagonist appeared", TextSpan(5, 29))),
            category = ContractCategory.MUST_ESTABLISH,
        ),
        result(
            "must_occur.event", VerificationStatus.PARTIAL, Confidence.MEDIUM,
            evidence = listOf(Evidence.unverified("Something happened")), note = "Implied but not explicit",
            fromCache = true,
        ),
        result(
            "must_not.exposition", VerificationStatus.VIOLATED,
            evidence = listOf(Evidence.unverified("Three paragraphs of history")), note = "Contains exposition dump",
            durationMs = 1200,
        ),
        result("must_achieve.hook", VerificationStatus.NOT_FOUND, Confidence.LOW, note = "No clear hook identified"),
        result("state_after.renick.location", VerificationStatus.ERROR, note = "Reply cut off"),
        chapter = ChapterRef("ch-02", null, 2),
        warnings = listOf("1 placeholder left"),
    )
}
