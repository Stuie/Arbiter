package ie.stu.arbiter.cli.output

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationSummary
import java.text.NumberFormat
import java.util.Locale

/** Small wording helpers shared by the text outputs. */
internal object Words {
    /** `satisfied`, `partial`, `not found`, `violated`, `error`, `skipped`. */
    fun status(status: VerificationStatus): String = when (status) {
        VerificationStatus.SATISFIED -> "satisfied"
        VerificationStatus.PARTIAL -> "partial"
        VerificationStatus.NOT_FOUND -> "not found"
        VerificationStatus.VIOLATED -> "violated"
        VerificationStatus.ERROR -> "error"
        VerificationStatus.SKIPPED -> "skipped"
    }

    /**
     * The label at the start of a result line (decision 0914): `PASS`, `PARTIAL`, `NOT FOUND`, `VIOLATED`,
     * `ERROR`, `SKIPPED`. Readable without colour, and the same width once padded to [BADGE_WIDTH].
     */
    fun badge(status: VerificationStatus): String = when (status) {
        VerificationStatus.SATISFIED -> "PASS"
        VerificationStatus.PARTIAL -> "PARTIAL"
        VerificationStatus.NOT_FOUND -> "NOT FOUND"
        VerificationStatus.VIOLATED -> "VIOLATED"
        VerificationStatus.ERROR -> "ERROR"
        VerificationStatus.SKIPPED -> "SKIPPED"
    }

    /** The width of the longest [badge]. */
    const val BADGE_WIDTH: Int = 9

    /** `Down the Rabbit-Hole [id: alice-ch01]`. */
    fun chapter(ref: ChapterRef): String = "${ref.displayName} [id: ${ref.id}]"

    /** `2. The Ferry`: the reading-order number (which `verify 2` accepts) and the chapter's name. */
    fun numbered(ref: ChapterRef): String = "${ref.order}. ${ref.displayName}"

    /** `12/15 satisfied, 2 partial, 1 not found, 0 violated, 0 errors` (every status, for detail lines). */
    fun summary(s: VerificationSummary): String =
        "${s.satisfied}/${s.total} satisfied, ${s.partial} partial, ${s.notFound} not found, " +
            "${s.violated} violated, ${count(s.errors, "error")}" + if (s.skipped > 0) ", ${s.skipped} skipped" else ""

    /**
     * `3 passed, 1 failed, 2 skipped` in their colours, leaving out counts of zero (decision 0914). "Failed" counts
     * partial, not found and violated; errors and skipped contracts are counted apart. `no contracts` when empty.
     */
    fun tally(s: VerificationSummary, style: Style = Style.PLAIN): String {
        val parts = buildList {
            if (s.satisfied > 0) add(style.pass("${number(s.satisfied)} passed"))
            if (s.failed > 0) add(style.fail("${number(s.failed)} failed"))
            if (s.errors > 0) add(style.error(count(s.errors, "error")))
            if (s.skipped > 0) add(style.skip("${number(s.skipped)} skipped"))
        }
        return if (parts.isEmpty()) style.dim("no contracts") else parts.joinToString(", ")
    }

    /** [tally] without colours, for comparing two summaries. */
    fun plainTally(s: VerificationSummary): String = tally(s, Style.PLAIN)

    /** `1 chapter`, `3 chapters`. */
    fun count(n: Int, noun: String, plural: String = noun + "s"): String = "${number(n)} ${if (n == 1) noun else plural}"

    /** `12,345`. */
    fun number(n: Number): String = NumberFormat.getIntegerInstance(Locale.ENGLISH).format(n)

    /** `850ms`, `12.3s`, `2m 05s`. */
    fun duration(ms: Long): String = when {
        ms < 1000 -> "${ms}ms"
        ms < 60_000 -> String.format(Locale.ROOT, "%.1fs", ms / 1000.0)
        else -> String.format(Locale.ROOT, "%dm %02ds", ms / 60_000, (ms % 60_000) / 1000)
    }
}
