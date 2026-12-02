package ie.stu.arbiter.cli.output

import ie.stu.arbiter.model.ChapterVerificationReport
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Formats verification reports as JSON.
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
