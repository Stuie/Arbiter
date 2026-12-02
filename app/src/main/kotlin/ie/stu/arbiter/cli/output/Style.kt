package ie.stu.arbiter.cli.output

import com.github.ajalt.mordant.rendering.TextColors
import com.github.ajalt.mordant.rendering.TextStyle
import com.github.ajalt.mordant.rendering.TextStyles
import ie.stu.arbiter.model.VerificationStatus

/**
 * Colours for text output (decision 0914):
 * - green: contracts that pass;
 * - red: contracts that fail (partial, not found, violated);
 * - yellow: skipped contracts (the chapter is not written yet) and warnings;
 * - magenta: errors (Arbiter could not reach a verdict);
 * - grey: detail such as notes, evidence and file names; bold: headings.
 *
 * With [enabled] false every function returns its text unchanged, so reports written to files, pipes and tests stay
 * plain. Styles are applied to single lines only, so the terminal's own rendering never splits a coloured span.
 */
class Style(val enabled: Boolean) {

    /** Text for something that passed. */
    fun pass(text: String): String = paint(TextColors.green, text)

    /** Text for something that failed. */
    fun fail(text: String): String = paint(TextColors.red, text)

    /** Text for something skipped, not yet checkable. */
    fun skip(text: String): String = paint(TextColors.yellow, text)

    /** A warning. */
    fun warn(text: String): String = paint(TextColors.yellow, text)

    /** An error: no verdict could be reached, or something stopped. */
    fun error(text: String): String = paint(TextColors.magenta, text)

    /** Secondary detail. */
    fun dim(text: String): String = paint(TextColors.gray, text)

    /** A heading. */
    fun bold(text: String): String = paint(TextStyles.bold.style, text)

    /** [text] in the colour of [status]. */
    fun status(status: VerificationStatus, text: String): String = when (status) {
        VerificationStatus.SATISFIED -> pass(text)
        VerificationStatus.PARTIAL, VerificationStatus.NOT_FOUND, VerificationStatus.VIOLATED -> fail(text)
        VerificationStatus.ERROR -> error(text)
        VerificationStatus.SKIPPED -> skip(text)
    }

    private fun paint(style: TextStyle, text: String): String = if (enabled && text.isNotEmpty()) style(text) else text

    companion object {
        /** No colours. */
        val PLAIN: Style = Style(enabled = false)
    }
}
