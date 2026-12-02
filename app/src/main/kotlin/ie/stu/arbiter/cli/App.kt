package ie.stu.arbiter.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.main
import com.github.ajalt.clikt.core.subcommands

/**
 * Main CLI application for Arbiter.
 */
class ArbiterCli : CliktCommand(name = "arbiter") {
    override fun help(context: com.github.ajalt.clikt.core.Context) =
        "Verify prose chapters against narrative contracts using a local LLM"

    override fun run() = Unit
}

fun main(args: Array<String>) = ArbiterCli()
    .subcommands(VerifyCommand())
    .main(args)
