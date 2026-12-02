package ie.stu.arbiter.contracts

import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.project.ContractsConfig
import ie.stu.arbiter.testing.TestChapters
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Plan §4 CON acceptance: `.md` and `.yaml` contract files give equivalent sets for equivalent content. */
class ContractFormatEquivalenceTest {

    @TempDir
    lateinit var dir: Path

    /** What must be equal across formats: everything except where the contract was declared. */
    private fun essence(contracts: List<Contract>) = contracts.map { listOf(it.path, it.description, it.category, it.scope) }

    @Test
    fun `the plan's checklist example and its YAML twin give the same contracts`() {
        val md = MarkdownContractParser.read(resource("contracts/equivalent/chapter.md"), "chapter.md")
        val yaml = YamlContractParser.read(resource("contracts/equivalent/chapter.yaml"), "chapter.yaml")

        assertEquals(essence(yaml.contracts), essence(md.contracts))
        assertEquals(yaml.chapter?.value, md.chapter?.value)
        assertTrue(md.warnings.isEmpty() && yaml.warnings.isEmpty())
        assertTrue(md.contracts.all { it.origin?.format == ContractFormat.MARKDOWN })
        assertTrue(yaml.contracts.all { it.origin?.format == ContractFormat.YAML })
    }

    @Test
    fun `the CLAUDE md example as a checklist equals the same content as YAML lists`() {
        val md = MarkdownContractParser.read(resource("contracts/claude-md-example.md"))
        val yaml = YamlContractParser.read(resource("contracts/claude-md-example-lists.yaml"))

        assertEquals(essence(yaml.contracts), essence(md.contracts))
        assertEquals(12, md.contracts.size)
        assertTrue(md.warnings.isEmpty(), md.warnings.toString())
    }

    @Test
    fun `equivalent files in a contracts directory give equal sets through ContractSources`() {
        val chapter = TestChapters.chapter(id = "ch-musykuvn-8x5a")
        val mdDir = dir.resolve("md").createDirectories()
        val yamlDir = dir.resolve("yaml").createDirectories()
        mdDir.resolve("contracts").createDirectories().resolve("ch.md").writeText(resource("contracts/equivalent/chapter.md"))
        yamlDir.resolve("contracts").createDirectories().resolve("ch.yaml").writeText(resource("contracts/equivalent/chapter.yaml"))

        val fromMd = ContractSources.create(ContractsConfig(), mdDir).contractsFor(chapter)
        val fromYaml = ContractSources.create(ContractsConfig(), yamlDir).contractsFor(chapter)

        assertEquals(essence(fromYaml.contracts), essence(fromMd.contracts))
        assertEquals(fromYaml.warnings.map { it.message }, fromMd.warnings.map { it.message })
        assertEquals(listOf("contracts/ch.md"), fromMd.sources)
        assertEquals(listOf("contracts/ch.yaml"), fromYaml.sources)
    }
}
