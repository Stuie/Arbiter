package ie.stu.arbiter.book

import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.ingest.ChapterKind
import ie.stu.arbiter.ingest.ChapterRef

/**
 * A set of chapters named in a book file (decision 1002): where a book contract applies, or what a group holds.
 *
 * The text is kept as written and resolved against the manuscript's chapters each time, so a selection follows
 * the manuscript as chapters are added, renamed or reordered. Grammar (case-insensitive):
 * - `all`, `everywhere`, `every chapter`, `all chapters`: every chapter;
 * - a **number**: the chapter at that position in reading order, as `arbiter verify 4` uses it (prologue
 *   included). `chapter 4` means the same when no chapter is titled "Chapter 4";
 * - a chapter **id** or **title** (exact, then ignoring case). Quotes force this reading: `"Salt and Iron"`;
 * - `prologue`, `epilogue`: the chapters of that kind;
 * - a **group** name from the book file's groups (`act 2`; spaces, case and punctuation are ignored);
 * - a **range**: `3 to 7`, `3..7`, `3-7`, `"The Ferry" to "The Wreck"`, and the open `10..` and `..5`;
 * - `before X`, `after X`: the chapters before or after chapter X;
 * - a **list** of any of these, separated by `,`, `;`, `and` or `&`.
 *
 * The whole text, and each list item, is first tried as a single chapter (id, title, group), so titles that
 * contain "and", "to" or a comma still resolve.
 *
 * @property text the selection as written, trimmed.
 */
data class ChapterSelection(val text: String) {

    /**
     * A problem found while resolving.
     *
     * @property message what is wrong, written for the author.
     * @property severity [Severity.WARNING] for a part that matches nothing (it is left out), [Severity.INFO] for
     *   a number that may have drifted from a "Chapter N" title.
     */
    data class Problem(val message: String, val severity: Severity)

    /**
     * The outcome of [resolve].
     *
     * @property chapters the chapters selected, in reading order, without duplicates.
     * @property problems parts that matched nothing, and numbers that may not mean what the author thinks.
     */
    data class Resolution(val chapters: List<ChapterRef>, val problems: List<Problem>)

    /** True for the selections that mean every chapter. */
    val isAll: Boolean get() = squash(text) in ALL_WORDS

    /**
     * The chapters this selection names among [chapters] (reading order), with [groups] by name.
     *
     * Never throws: parts that match nothing become [Problem]s and select nothing.
     */
    fun resolve(chapters: List<ChapterRef>, groups: Map<String, ChapterSelection> = emptyMap()): Resolution =
        Resolver(chapters, groups.mapKeys { squash(it.key) }).run(this)

    /** The text as written. */
    override fun toString(): String = text

    private class Resolver(val chapters: List<ChapterRef>, val groups: Map<String, ChapterSelection>) {
        val problems = ArrayList<Problem>()
        val visiting = HashSet<String>()

        fun run(selection: ChapterSelection): Resolution {
            val picked = select(selection.text)
            val wanted = picked.mapTo(HashSet()) { it.id }
            return Resolution(chapters.filter { it.id in wanted }, problems.distinct())
        }

        /** The chapters [text] selects (a whole selection, possibly a list). */
        fun select(text: String): List<ChapterRef> {
            val trimmed = text.trim()
            if (trimmed.isEmpty() || squash(trimmed) in ALL_WORDS) return chapters
            term(trimmed, quiet = true)?.let { return it }
            val parts = splitList(trimmed)
            if (parts.size == 1) {
                return term(parts[0], quiet = false).orEmpty()
            }
            return parts.flatMap { term(it, quiet = false).orEmpty() }
        }

        /**
         * One list item: a single chapter, kind, group, range, or before/after. Null when nothing matches; then,
         * unless [quiet], a WARNING is recorded.
         */
        fun term(raw: String, quiet: Boolean): List<ChapterRef>? {
            val text = raw.trim()
            unquote(text)?.let { inner ->
                return single(inner, allowNumber = false)?.let(::listOf) ?: miss(text, inner, quiet)
            }
            if (squash(text) in ALL_WORDS) return chapters
            when (squash(text)) {
                "prologue", "theprologue" -> return byKind(ChapterKind.PROLOGUE, text, quiet)
                "epilogue", "theepilogue" -> return byKind(ChapterKind.EPILOGUE, text, quiet)
            }
            single(text, allowNumber = true)?.let { return listOf(it) }
            group(text)?.let { return it }
            BEFORE_AFTER.matchEntire(text)?.let { m ->
                val anchor = single(stripQuotes(m.groupValues[2]), allowNumber = unquote(m.groupValues[2].trim()) == null)
                    ?: return miss(text, m.groupValues[2], quiet)
                return if (m.groupValues[1].equals("before", ignoreCase = true)) {
                    chapters.filter { it.order < anchor.order }
                } else {
                    chapters.filter { it.order > anchor.order }
                }
            }
            range(text)?.let { (from, to) ->
                val start = if (from == null) chapters.firstOrNull() else endpoint(from)
                val end = if (to == null) chapters.lastOrNull() else endpoint(to)
                if (start == null || end == null) {
                    if (!quiet) {
                        val missing = listOfNotNull(from?.takeIf { endpoint(it) == null }, to?.takeIf { endpoint(it) == null })
                        missing.forEach { miss(text, it, quiet = false) }
                    }
                    return if (quiet) null else emptyList()
                }
                if (start.order > end.order) {
                    if (!quiet) {
                        problems += Problem(
                            "'$text' runs backwards (${describe(start)} comes after ${describe(end)}), so it selects no chapter",
                            Severity.WARNING,
                        )
                    }
                    return if (quiet) null else emptyList()
                }
                return chapters.filter { it.order in start.order..end.order }
            }
            return miss(text, text, quiet)
        }

        /** One end of a range: a single chapter (number, id or title). */
        fun endpoint(text: String): ChapterRef? {
            val quoted = unquote(text.trim())
            return if (quoted != null) single(quoted, allowNumber = false) else single(text.trim(), allowNumber = true)
        }

        /**
         * A single chapter: by number (position, when [allowNumber]), then id, then title, then title or id ignoring
         * case, then `chapter N` as a position. Numbers that may have drifted from a "Chapter N" title add an INFO.
         */
        fun single(text: String, allowNumber: Boolean): ChapterRef? {
            val value = text.trim()
            if (value.isEmpty()) return null
            if (allowNumber) number(value)?.let { n ->
                val ref = chapters.firstOrNull { it.order == n } ?: chapters.firstOrNull { it.id == value }
                if (ref != null) drift(n, ref)
                return ref
            }
            chapters.firstOrNull { it.id == value }?.let { return it }
            chapters.firstOrNull { it.displayName.trim() == value }?.let { return it }
            chapters.firstOrNull { it.displayName.trim().equals(value, ignoreCase = true) }?.let { return it }
            chapters.firstOrNull { it.id.equals(value, ignoreCase = true) }?.let { return it }
            if (allowNumber) {
                CHAPTER_N.matchEntire(value)?.let { m ->
                    val n = m.groupValues[1].toInt()
                    return chapters.firstOrNull { it.order == n }?.also { drift(n, it) }
                }
            }
            return null
        }

        fun group(text: String): List<ChapterRef>? {
            val key = squash(text)
            val selection = groups[key] ?: return null
            if (!visiting.add(key)) {
                problems += Problem("Group '$text' includes itself, so the repeated part selects nothing", Severity.WARNING)
                return emptyList()
            }
            try {
                return select(selection.text)
            } finally {
                visiting.remove(key)
            }
        }

        fun byKind(kind: ChapterKind, text: String, quiet: Boolean): List<ChapterRef>? {
            val found = chapters.filter { it.kind == kind }
            if (found.isEmpty()) {
                // A chapter may be titled "Prologue" without being marked as one.
                single(text, allowNumber = false)?.let { return listOf(it) }
                if (quiet) return null
                problems += Problem("'$text' selects no chapter: the manuscript has no ${kind.name.lowercase()}", Severity.WARNING)
                return emptyList()
            }
            return found
        }

        /**
         * Warns (INFO) when position [n] lands on a chapter titled "Chapter M" with M ≠ n, or when another chapter
         * is titled "Chapter n": numbers are positions in reading order, not the numbers in titles.
         */
        fun drift(n: Int, ref: ChapterRef) {
            val titled = CHAPTER_N.matchEntire(ref.displayName.trim())?.groupValues?.get(1)?.toIntOrNull()
            if (titled != null && titled != n) {
                problems += Problem(
                    "$n is position $n in reading order, which is \"${ref.displayName}\"; numbers count every chapter, " +
                        "the prologue included. Use the title to be sure",
                    Severity.INFO,
                )
                return
            }
            val namesake = chapters.firstOrNull { it.id != ref.id && CHAPTER_N.matchEntire(it.displayName.trim())?.groupValues?.get(1)?.toIntOrNull() == n }
            if (namesake != null) {
                problems += Problem(
                    "$n is position $n in reading order, which is ${describe(ref)}, not \"${namesake.displayName}\" " +
                        "(position ${namesake.order}). Use the title to be sure",
                    Severity.INFO,
                )
            }
        }

        fun miss(text: String, value: String, quiet: Boolean): List<ChapterRef>? {
            if (quiet) return null
            val hint = suggestion(value)?.let { "; did you mean $it?" } ?: ""
            problems += Problem("'$text' matches no chapter${if (groups.isNotEmpty()) " or group" else ""}$hint", Severity.WARNING)
            return emptyList()
        }

        fun suggestion(value: String): String? {
            val wanted = squash(value)
            if (wanted.isEmpty()) return null
            val candidates = chapters.flatMap { listOf(it.displayName.trim(), it.id) } + groups.keys.toList()
            return candidates
                .map { it to levenshtein(wanted, squash(it)) }
                .filter { (c, d) -> d <= (squash(c).length / 3).coerceIn(1, 3) }
                .minByOrNull { it.second }
                ?.first
                ?.let { "'$it'" }
        }

        fun describe(ref: ChapterRef): String = "${ref.order}. ${ref.displayName}"
    }

    companion object {
        private val ALL_WORDS = setOf("all", "everywhere", "everychapter", "allchapters", "allofthem", "inall")
        private val BEFORE_AFTER = Regex("^(before|after)\\s+(.+)$", RegexOption.IGNORE_CASE)
        private val CHAPTER_N = Regex("^chapters?\\s+(\\d{1,4})$", RegexOption.IGNORE_CASE)
        private val NUMBER = Regex("^\\d{1,4}$")
        private val RANGE_TO = Regex("^(.+?)\\s+to\\s+(.+)$", RegexOption.IGNORE_CASE)
        private val RANGE_DOTS = Regex("^(.*?)\\s*\\.\\.\\s*(.*)$")
        private val RANGE_DASH = Regex("^(\\d{1,4})\\s*[-–—]\\s*(\\d{1,4})$")
        private val CHAPTERS_PREFIX = Regex("^chapters?\\s+", RegexOption.IGNORE_CASE)
        private val LIST_SEPARATOR = Regex("\\s*[,;&]\\s*|\\s+and\\s+", RegexOption.IGNORE_CASE)

        /** Selects every chapter. */
        val ALL: ChapterSelection = ChapterSelection("all")

        /** Lower-cases [text] and keeps only letters and digits, so `Act 2`, `act-2` and `act2` compare equal. */
        fun squash(text: String): String = buildString { for (c in text) if (c.isLetterOrDigit()) append(c.lowercaseChar()) }

        private fun number(text: String): Int? = if (NUMBER.matches(text)) text.toInt() else null

        /** The text inside matching straight or curly quotes, or null when [text] is not quoted. */
        internal fun unquote(text: String): String? {
            if (text.length < 2) return null
            val pairs = mapOf('"' to '"', '\'' to '\'', '“' to '”', '‘' to '’')
            val close = pairs[text.first()] ?: return null
            return if (text.last() == close && text.indexOf(close, 1) == text.length - 1) text.substring(1, text.length - 1).trim() else null
        }

        private fun stripQuotes(text: String): String = unquote(text.trim()) ?: text.trim()

        /** `(from, to)` for a range (either end may be null for an open range), or null when [text] is not one. */
        private fun range(text: String): Pair<String?, String?>? {
            val body = text.replaceFirst(CHAPTERS_PREFIX, "")
            RANGE_DASH.matchEntire(body)?.let { return it.groupValues[1] to it.groupValues[2] }
            RANGE_DOTS.matchEntire(body)?.let { m ->
                val from = m.groupValues[1].trim().ifEmpty { null }
                val to = m.groupValues[2].trim().ifEmpty { null }
                if (from == null && to == null) return null
                return from to to
            }
            RANGE_TO.matchEntire(body)?.let { return it.groupValues[1].trim() to it.groupValues[2].trim() }
            return null
        }

        /** Splits a list on `,`, `;`, `&` and `and`, outside quotes. */
        internal fun splitList(text: String): List<String> {
            val parts = ArrayList<String>()
            val current = StringBuilder()
            var quote: Char? = null
            var i = 0
            while (i < text.length) {
                val c = text[i]
                val q = quote
                if (q != null) {
                    current.append(c)
                    if (c == closing(q)) quote = null
                    i++
                    continue
                }
                if (c in "\"'“‘" && (current.isBlank())) {
                    quote = c
                    current.append(c)
                    i++
                    continue
                }
                val match = LIST_SEPARATOR.find(text, i)
                if (match != null && match.range.first == i) {
                    parts += current.toString()
                    current.clear()
                    i = match.range.last + 1
                    continue
                }
                current.append(c)
                i++
            }
            parts += current.toString()
            return parts.map { it.trim() }.filter { it.isNotEmpty() }
        }

        private fun closing(open: Char): Char = when (open) {
            '“' -> '”'
            '‘' -> '’'
            else -> open
        }

        private fun levenshtein(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length
            var previous = IntArray(b.length + 1) { it }
            var current = IntArray(b.length + 1)
            for (i in 1..a.length) {
                current[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
                }
                val swap = previous
                previous = current
                current = swap
            }
            return previous[b.length]
        }
    }
}
