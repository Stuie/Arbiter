package ie.stu.arbiter.cli.output

import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.model.VerificationSummary
import java.text.NumberFormat
import java.util.Locale

/** Small wording helpers shared by the text outputs. */
internal object Words {
    /** `satisfied`, `partial`, `not found`, `violated`, `error`. */
    fun status(status: VerificationStatus): String = when (status) {
        VerificationStatus.SATISFIED -> "satisfied"
        VerificationStatus.PARTIAL -> "partial"
        VerificationStatus.NOT_FOUND -> "not found"
        VerificationStatus.VIOLATED -> "violated"
        VerificationStatus.ERROR -> "error"
    }

    /** A four-character marker that reads in any terminal: `[OK]`, `[??]`, `[--]`, `[!!]`, `[ER]`. */
    fun marker(status: VerificationStatus): String = when (status) {
        VerificationStatus.SATISFIED -> "[OK]"
        VerificationStatus.PARTIAL -> "[??]"
        VerificationStatus.NOT_FOUND -> "[--]"
        VerificationStatus.VIOLATED -> "[!!]"
        VerificationStatus.ERROR -> "[ER]"
    }

    /** `Down the Rabbit-Hole [id: alice-ch01]`. */
    fun chapter(ref: ChapterRef): String = "${ref.displayName} [id: ${ref.id}]"

    /** `12/15 satisfied, 2 partial, 1 not found, 0 violated, 0 errors`. */
    fun summary(s: VerificationSummary): String =
        "${s.satisfied}/${s.total} satisfied, ${s.partial} partial, ${s.notFound} not found, " +
            "${s.violated} violated, ${count(s.errors, "error")}"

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
