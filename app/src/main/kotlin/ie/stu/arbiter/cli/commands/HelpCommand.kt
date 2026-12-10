package ie.stu.arbiter.cli.commands

import com.github.ajalt.clikt.core.context
import com.github.ajalt.clikt.core.terminal
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import ie.stu.arbiter.cli.ArbiterCli
import ie.stu.arbiter.cli.ArbiterCommand
import ie.stu.arbiter.cli.CliEnvironment
import ie.stu.arbiter.cli.ExitCodes
import ie.stu.arbiter.cli.help.HelpTopics

/**
 * `arbiter help [TOPIC...]` (decision 0860): prints help topics, the guides to contract files, book files,
 * sources and settings that a bundle without the `docs` folder still has. With no topic it lists them; `all`
 * prints every one; a command's name shows that command's `--help`. Needs no project and no model.
 */
class HelpCommand(env: CliEnvironment) : ArbiterCommand("help", env) {

    override val helpText: String =
        "Explain contract files, book files, manuscripts, settings and more.\n\n" +
            "With no TOPIC, lists the topics. 'arbiter help all' prints every topic, one after another. A command's " +
            "name shows its options, like 'arbiter COMMAND --help' (but 'arbiter help contracts' is the topic; " +
            "'arbiter contracts --help' shows the command). Needs no project and no model."

    private val names: List<String> by argument(
        "TOPIC",
        help = "A help topic (contracts, book, writing, agents, ...), 'all', or a command name",
    ).multiple()

    override suspend fun execute(): Int {
        if (names.isEmpty()) {
            console.out(index())
            return ExitCodes.OK
        }
        val commands = commandNames()
        for (name in names) {
            val key = name.trim().lowercase()
            val topic = HelpTopics.find(key)
            when {
                key == HelpTopics.ALL_TOPICS -> console.out(all())
                topic != null -> console.out(HelpTopics.text(topic))
                key in commands -> showCommandHelp(key)
                else -> {
                    val suggestion = closest(key, HelpTopics.ALL.map { it.name } + commands)
                    console.error(
                        "There is no help topic '$name'" + (suggestion?.let { "; did you mean '$it'?" } ?: "."),
                        "Run 'arbiter help' to list the topics and commands.",
                    )
                    return ExitCodes.INPUT
                }
            }
        }
        return ExitCodes.OK
    }

    /** The list `arbiter help` prints with no topic. */
    private fun index(): String = buildString {
        appendLine("Help topics: arbiter help TOPIC")
        appendLine()
        append(topicList(indent = "  "))
        appendLine()
        appendLine("Each command's options: arbiter COMMAND --help, or arbiter help COMMAND.")
        appendLine("Commands: ${commandNames().joinToString(", ")}.")
        appendLine()
        appendLine("AI assistants helping an author: start with 'arbiter help agents'.")
    }

    /** Every topic, separated by a rule. */
    private fun all(): String = HelpTopics.ALL.joinToString("\n\n" + "=".repeat(78) + "\n\n") { HelpTopics.text(it).trimEnd() }

    /** The names of Arbiter's commands, as the root command registers them. */
    private fun commandNames(): List<String> =
        currentContext.parent?.command?.registeredSubcommands()?.map { it.commandName }.orEmpty()

    /** Prints `arbiter [name] --help` through a fresh command tree that writes to this terminal. */
    private fun showCommandHelp(name: String) {
        val cli = ArbiterCli.create(env)
        val terminal = terminal
        cli.context { this.terminal = terminal }
        cli.execute(arrayOf(name, "--help"))
    }

    private fun closest(name: String, candidates: List<String>): String? = candidates
        .map { it to editDistance(name, it) }
        .filter { (candidate, distance) -> distance <= (candidate.length / 3).coerceIn(1, 3) }
        .minByOrNull { it.second }
        ?.first

    private fun editDistance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            previous = current
        }
        return previous[b.length]
    }

    companion object {
        /**
         * The topics as an aligned list, one per line, followed by `all`. Used by `arbiter help` and by the
         * root command's `--help`.
         */
        fun topicList(indent: String): String {
            val rows = HelpTopics.ALL.map { it.name to it.summary } + (HelpTopics.ALL_TOPICS to "Every topic, one after another")
            val width = rows.maxOf { it.first.length }
            return rows.joinToString("") { (name, summary) -> "$indent${name.padEnd(width)}  $summary\n" }
        }
    }
}
