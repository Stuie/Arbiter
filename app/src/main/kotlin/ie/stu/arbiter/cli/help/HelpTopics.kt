package ie.stu.arbiter.cli.help

/**
 * The help topics `arbiter help TOPIC` prints (decision 0860): plain-text resources under `/help/` in the jar,
 * written for a terminal and for AI assistants, so a bundle without the `docs` folder still explains how to write
 * contract files.
 *
 * A line holding only `@include examples/NAME` (after its indentation) is replaced by the example file, each line
 * indented like the directive. Examples are complete files that the tests parse, so the help never shows a
 * contract file Arbiter would not read cleanly.
 */
object HelpTopics {

    /**
     * A help topic.
     *
     * @property name what follows `arbiter help`.
     * @property summary one line for the topic lists, at most [SUMMARY_WIDTH] characters.
     */
    data class Topic(val name: String, val summary: String)

    /** The widest a summary may be, so the root help's topic list fits in 78 columns. */
    const val SUMMARY_WIDTH: Int = 66

    /** The topics, in the order `arbiter help all` prints them. */
    val ALL: List<Topic> = listOf(
        Topic("contracts", "Chapter contract files: categories, Markdown and YAML formats"),
        Topic("book", "Book files: targets, groups, placements, canon, continuity"),
        Topic("writing", "How to write contracts that check well, with examples"),
        Topic("agents", "For AI assistants helping an author write contracts"),
        Topic("sources", "Manuscripts: Neo, chapter folders, Markdown, text and Word"),
        Topic("ingest", "Leaving notes and markers out of the text the model reads"),
        Topic("config", "Every setting in arbiter.yaml"),
        Topic("report", "Verdicts, evidence, the cache, exit codes and JSON output"),
        Topic("integrate", "Connecting another book format or tool to Arbiter"),
    )

    /** The topic that prints every other one. */
    const val ALL_TOPICS: String = "all"

    /** Other names people try for a topic. */
    private val ALIASES: Map<String, String> = mapOf(
        "contract" to "contracts",
        "books" to "book",
        "book-files" to "book",
        "write" to "writing",
        "agent" to "agents",
        "ai" to "agents",
        "assistant" to "agents",
        "source" to "sources",
        "manuscript" to "sources",
        "rules" to "ingest",
        "arbiter.yaml" to "config",
        "settings" to "config",
        "json" to "report",
        "exit-codes" to "report",
        "developers" to "integrate",
    )

    /** The example files the topics include, by name under `examples/`. */
    val EXAMPLES: List<String> = listOf("chapter.md", "chapter.yaml", "book.md", "book.yaml", "from-notes.md", "arbiter.yaml")

    private val INCLUDE = Regex("^([ \\t]*)@include[ \\t]+(\\S+)[ \\t]*$")

    /** The topic called [name] (or one of its other names), ignoring case; null when there is none. */
    fun find(name: String): Topic? {
        val key = name.trim().lowercase()
        val resolved = ALIASES[key] ?: key
        return ALL.firstOrNull { it.name == resolved }
    }

    /** The text of [topic], with its examples included. */
    fun text(topic: Topic): String = expand(raw(topic))

    /** The text of [topic] as stored, with `@include` lines unexpanded (for tests). */
    fun raw(topic: Topic): String = resource("${topic.name}.txt")

    /** The example file [name] (one of [EXAMPLES]). */
    fun example(name: String): String = resource("examples/$name")

    /** [text] with each `@include` line replaced by the file it names. */
    fun expand(text: String): String = text.lines().joinToString("\n") { line ->
        val match = INCLUDE.matchEntire(line) ?: return@joinToString line
        val indent = match.groupValues[1]
        resource(match.groupValues[2]).trimEnd('\n').lines().joinToString("\n") { if (it.isEmpty()) "" else indent + it }
    }

    private fun resource(path: String): String {
        val stream = HelpTopics::class.java.getResourceAsStream("/help/$path")
            ?: throw IllegalStateException("Help resource /help/$path is missing from the build")
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }.replace("\r\n", "\n")
    }
}
