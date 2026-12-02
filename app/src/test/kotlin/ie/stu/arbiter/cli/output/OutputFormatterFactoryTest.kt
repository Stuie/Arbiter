package ie.stu.arbiter.cli.output

import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OutputFormatterFactoryTest {

    @Test
    fun `createFormatter returns TextFormatter for TEXT format`() {
        val formatter = createFormatter(OutputFormat.TEXT)

        assertIs<TextFormatter>(formatter)
    }

    @Test
    fun `createFormatter returns JsonFormatter for JSON format`() {
        val formatter = createFormatter(OutputFormat.JSON)

        assertIs<JsonFormatter>(formatter)
    }

    @Test
    fun `all OutputFormat values have corresponding formatter`() {
        // Ensure each enum value can create a formatter without throwing
        OutputFormat.entries.forEach { format ->
            val formatter = createFormatter(format, showTimings = true, problemsOnly = true)
            assertIs<OutputFormatter>(formatter)
        }
    }

    @Test
    fun `OutputFormat enum has expected values`() {
        val formats = OutputFormat.entries

        assertTrue(formats.contains(OutputFormat.TEXT))
        assertTrue(formats.contains(OutputFormat.JSON))
    }
}
