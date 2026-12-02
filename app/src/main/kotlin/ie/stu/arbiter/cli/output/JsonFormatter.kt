package ie.stu.arbiter.cli.output

import ie.stu.arbiter.model.ChapterVerificationReport
import kotlinx.serialization.json.Json

/**
 * Formats verification reports as JSON (report schema version 2: stats, warnings and evidence spans included).
 */
class JsonFormatter : OutputFormatter {

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    override fun format(report: ChapterVerificationReport): String {
        return json.encodeToString(report)
    }
}
