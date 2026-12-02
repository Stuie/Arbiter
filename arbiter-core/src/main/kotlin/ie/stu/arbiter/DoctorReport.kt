package ie.stu.arbiter

import ie.stu.arbiter.llm.LlmHealth

/**
 * The result of [Arbiter.doctor]: one [DoctorCheck] per aspect, in a fixed order (decision 0806).
 *
 * @property checks the checks, in the order of [DoctorCheck.Kind].
 * @property health the backend's own answer, when it could be asked.
 */
data class DoctorReport(
    val checks: List<DoctorCheck>,
    val health: LlmHealth? = null,
) {
    /** The check of [kind], if it ran. */
    operator fun get(kind: DoctorCheck.Kind): DoctorCheck? = checks.firstOrNull { it.kind == kind }

    /** The most serious status of any check ([DoctorCheck.Status.OK] when there are none). */
    val worst: DoctorCheck.Status get() = checks.maxOfOrNull { it.status } ?: DoctorCheck.Status.OK

    /** True when no check is an [DoctorCheck.Status.ERROR]. */
    val ok: Boolean get() = worst < DoctorCheck.Status.ERROR

    /**
     * True when a backend-side check ([DoctorCheck.Kind.BACKEND] or [DoctorCheck.Kind.MODEL]) failed, which the
     * CLI reports with exit code 3; other errors are configuration or input problems (exit code 2).
     */
    val backendUnavailable: Boolean
        get() = checks.any { it.status == DoctorCheck.Status.ERROR && it.kind in BACKEND_KINDS }

    private companion object {
        val BACKEND_KINDS = setOf(DoctorCheck.Kind.BACKEND, DoctorCheck.Kind.MODEL)
    }
}

/**
 * One aspect checked by [Arbiter.doctor].
 *
 * @property kind what was checked.
 * @property status how it went.
 * @property message what was found, written for the author.
 * @property hint what to do about it, when there is something to do.
 */
data class DoctorCheck(
    val kind: Kind,
    val status: Status,
    val message: String,
    val hint: String? = null,
) {
    /** What a check is about, in report order. */
    enum class Kind(val title: String) {
        /** Where the configuration came from, and anything resolved with a warning. */
        CONFIG("Config"),

        /** Whether the manuscript source can be opened and its chapters listed. */
        SOURCE("Source"),

        /** How many chapters there are, and whether each one loads. */
        CHAPTERS("Chapters"),

        /** Contract files and lint problems. */
        CONTRACTS("Contracts"),

        /** Whether the LLM backend can be created and reached. */
        BACKEND("Backend"),

        /** Whether the configured model is available, and whether it supports reasoning effort. */
        MODEL("Model"),

        /** The model's context window against the configured window and the largest chapter. */
        CONTEXT("Context window"),

        /** Whether the cache directory is writable. */
        CACHE("Cache"),
    }

    /** Outcome of a check, from best to worst. */
    enum class Status {
        /** Fine. */
        OK,

        /** Nothing wrong; extra information (also used for checks that were skipped). */
        INFO,

        /** Works, but something deserves attention. */
        WARNING,

        /** Broken: verification will fail or be wrong until this is fixed. */
        ERROR,
    }
}
