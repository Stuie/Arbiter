package ie.stu.arbiter.cli.help

import ie.stu.arbiter.contracts.ContractFileContent
import ie.stu.arbiter.contracts.ContractLinter
import ie.stu.arbiter.contracts.MarkdownContractParser
import ie.stu.arbiter.contracts.YamlContractParser
import ie.stu.arbiter.project.ProjectConfigParser
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The examples in the README and the user guide work as shown (decision 0860): every complete contract file is read
 * without a warning, every arbiter.yaml snippet is a valid setting, and the README shows the help topics' examples
 * exactly.
 */
class DocsExamplesTest {

    /** A fenced block, with the paragraph before it (which may say the block is only a reference). */
    private data class Block(val doc: String, val line: Int, val language: String, val text: String, val before: String) {
        override fun toString(): String = "$doc line $line"
    }

    private val docs = listOf("README.md", "docs/USER_GUIDE.md")

    private fun blocks(): List<Block> = docs.flatMap { doc ->
        val text = Path.of("..", doc).readText().replace("\r\n", "\n")
        FENCE.findAll(text).map { m ->
            val preceding = text.substring(0, m.range.first)
            val paragraph = preceding.trimEnd().substringAfterLast("\n\n")
            Block(doc, preceding.count { it == '\n' } + 1, m.groupValues[1], m.groupValues[2], paragraph)
        }.toList()
    }

    @Test
    fun `every complete contract file in the docs is read without a warning`() {
        val files = blocks().filter { isContractFile(it) }
        assertTrue(files.size >= 8, "found ${files.size} contract files")
        for (block in files) {
            val content = if (block.language.startsWith("m")) MarkdownContractParser.read(block.text, block.doc)
            else YamlContractParser.read(block.text, block.doc)
            assertClean(block, content)
        }
    }

    @Test
    fun `every arbiter yaml snippet in the docs is valid`() {
        // A reference that lists every key at once, introduced as "not a working file", is not checked.
        val snippets = blocks().filter {
            it.language.startsWith("y") && !isContractFile(it) && SETTINGS.containsMatchIn(it.text) && "not a working file" !in it.before
        }
        assertTrue(snippets.size >= 8, "found ${snippets.size} snippets")
        for (block in snippets) {
            val yaml = if (Regex("(?m)^source:").containsMatchIn(block.text)) block.text
            else "source:\n  type: file\n  path: chapter.md\n" + block.text
            try {
                ProjectConfigParser.parse(yaml)
            } catch (e: Exception) {
                fail("$block: ${e.message}")
            }
        }
    }

    @Test
    fun `the README shows the help examples exactly`() {
        val readme = Path.of("..", "README.md").readText().replace("\r\n", "\n")
        for (name in listOf("chapter.md", "chapter.yaml", "from-notes.md", "book.md")) {
            assertTrue(HelpTopics.example(name).trimEnd() + "\n```" in readme, "README shows examples/$name as it is")
        }
    }

    private fun isContractFile(block: Block): Boolean =
        if (block.language.startsWith("m")) CONTRACT_FRONT_MATTER.containsMatchIn(block.text)
        else Regex("(?m)^(chapter|book):").containsMatchIn(block.text) && !SETTINGS.containsMatchIn(block.text)

    private fun assertClean(block: Block, content: ContractFileContent) {
        assertTrue(content.usable, "$block is unusable: ${content.warnings.map { it.render() }}")
        assertTrue(content.warnings.isEmpty(), "$block: ${content.warnings.map { it.render() }}")
        val contracts = content.contracts + content.book?.contracts.orEmpty().map { it.contract }
        assertTrue(contracts.isNotEmpty(), "$block holds no contracts")
        val lint = ContractLinter().lint(contracts)
        assertTrue(lint.isEmpty(), "$block: ${lint.map { it.render() }}")
    }

    private companion object {
        val FENCE = Regex("```(markdown|md|yaml|yml)\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)
        val CONTRACT_FRONT_MATTER = Regex("\\A---\\n(chapter|book):")
        val SETTINGS = Regex("(?m)^(source|ingest|contracts|llm|verify|cache):")
    }
}
