package ie.stu.arbiter.cli

import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.output.MordantHelpFormatter
import com.github.ajalt.mordant.rendering.Whitespace
import com.github.ajalt.mordant.rendering.Widget
import com.github.ajalt.mordant.widgets.Text

/**
 * Clikt's help layout, except that a command's epilog is printed as written (decision 0860). Clikt rewraps help
 * text and collapses runs of spaces, which would undo the columns of the help-topic list; every epilog in Arbiter
 * is written already wrapped to fit 78 columns.
 */
class ArbiterHelpFormatter(context: Context) : MordantHelpFormatter(context) {
    override fun renderEpilog(epilog: String): Widget = Text(epilog, whitespace = Whitespace.PRE)
}
