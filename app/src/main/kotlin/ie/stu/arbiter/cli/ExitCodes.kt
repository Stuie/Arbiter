package ie.stu.arbiter.cli

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.isBackendUnavailable

/**
 * The process exit codes (plan §5, decision 0009). A run that has several outcomes exits with the highest code
 * that applies: a backend failure (3) outranks an input problem (2), which outranks contract problems (1).
 */
object ExitCodes {
    /** No results at or above the `--fail-on` threshold. */
    const val OK: Int = 0

    /** Contract problems at or above the `--fail-on` threshold. */
    const val PROBLEMS: Int = 1

    /** Usage, configuration or input error (also an unexpected internal error; decision 0853). */
    const val INPUT: Int = 2

    /** The model backend is unreachable, rejected the key, or does not have the model. */
    const val BACKEND: Int = 3

    /** The exit code for a run that failed with [error]. */
    fun forError(error: ArbiterException): Int = if (error.isBackendUnavailable) BACKEND else INPUT
}
