package ie.stu.arbiter.book

/**
 * The small grammars of book files (decisions 1002–1004): count ranges, placement headings and YAML placement
 * keys, and the names of targets. Pure functions; callers turn failures into warnings.
 */
object BookSyntax {

    /** The outcome of parsing: a value or a message saying what is wrong. */
    sealed interface Parsed<out T> {
        /** Parsed successfully. */
        data class Ok<T>(val value: T) : Parsed<T>

        /** Not understood; [message] is written for the author. */
        data class Bad(val message: String) : Parsed<Nothing>
    }

    private const val NUM = "(\\d[\\d,_]*(?:\\.\\d+)?\\s*k?)"
    private val BOTH = Regex("^$NUM\\s*(?:\\.\\.|to|-|–|—)\\s*$NUM$", RegexOption.IGNORE_CASE)
    private val MAX_ONLY = Regex("^(?:\\.\\.|at most|up to|no more than|not more than|max(?:imum)?:?|≤|<=)\\s*$NUM$", RegexOption.IGNORE_CASE)
    private val MAX_AFTER = Regex("^$NUM\\s*(?:or fewer|or less|at most|max(?:imum)?)$", RegexOption.IGNORE_CASE)
    private val MIN_ONLY = Regex("^(?:at least|no fewer than|no less than|not less than|min(?:imum)?:?|≥|>=)\\s*$NUM$", RegexOption.IGNORE_CASE)
    private val MIN_AFTER = Regex("^$NUM\\s*(?:\\.\\.|or more|\\+|at least|min(?:imum)?)$", RegexOption.IGNORE_CASE)
    private val EXACT = Regex("^(?:exactly\\s+)?$NUM$", RegexOption.IGNORE_CASE)

    /**
     * A count range: `80000..95000`, `80,000 to 95,000`, `80k-95k`, `..6000`, `at most 6,000`, `up to 10`,
     * `2000..`, `at least 2,000`, `4 or more`, `22`, `exactly 22`.
     */
    fun range(text: String): Parsed<CountRange> {
        val raw = text.trim()
        fun bad() = Parsed.Bad("'$raw' is not a count; write for example '80,000 to 95,000', 'at most 6,000' or 'at least 20'")
        // A sentence-ending full stop is not part of the count ("at most 10."), but `2000..` is an open range.
        val candidates = if (raw.endsWith(".") && !raw.endsWith("..")) listOf(raw, raw.trimEnd('.').trim()) else listOf(raw)
        for (c in candidates) {
            BOTH.matchEntire(c)?.let { m ->
                val min = number(m.groupValues[1]) ?: return bad()
                val max = number(m.groupValues[2]) ?: return bad()
                if (min > max) return Parsed.Bad("'$raw' has its minimum above its maximum")
                return Parsed.Ok(CountRange(min, max))
            }
            (MAX_ONLY.matchEntire(c) ?: MAX_AFTER.matchEntire(c))?.let { m ->
                return number(m.groupValues[1])?.let { Parsed.Ok(CountRange(max = it)) } ?: bad()
            }
            (MIN_ONLY.matchEntire(c) ?: MIN_AFTER.matchEntire(c))?.let { m ->
                return number(m.groupValues[1])?.let { Parsed.Ok(CountRange(min = it)) } ?: bad()
            }
            EXACT.matchEntire(c)?.let { m ->
                return number(m.groupValues[1])?.let { Parsed.Ok(CountRange(it, it)) } ?: bad()
            }
        }
        return bad()
    }

    /** `80,000` → 80000, `80k` → 80000, `1.5k` → 1500; null when not a whole number below about two billion. */
    internal fun number(text: String): Int? {
        var t = text.trim().lowercase().replace(",", "").replace("_", "").replace(" ", "")
        var factor = 1.0
        if (t.endsWith("k")) {
            factor = 1000.0
            t = t.dropLast(1)
        }
        val value = t.toDoubleOrNull() ?: return null
        val scaled = value * factor
        if (scaled < 0 || scaled > Int.MAX_VALUE || scaled != Math.floor(scaled)) return null
        return scaled.toInt()
    }

    private val EVERYWHERE = setOf("everywhere", "ineverychapter", "everychapter", "inallchapters", "allchapters", "all", "inall")
    private val SOMEWHERE = Regex("^somewhere(?:\\s+in\\s+(.+))?$", RegexOption.IGNORE_CASE)
    private val FIRST_IN = Regex("^first\\s+in\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val AT_LEAST = Regex("^(?:in\\s+)?at\\s+least\\s+(\\d{1,4})(?:\\s+chapters?)?(?:\\s+(?:of|in)\\s+(.+))?$", RegexOption.IGNORE_CASE)
    private val AT_MOST = Regex("^(?:in\\s+)?at\\s+most\\s+(\\d{1,4})(?:\\s+chapters?)?(?:\\s+(?:of|in)\\s+(.+))?$", RegexOption.IGNORE_CASE)
    private val EVERY = Regex("^(?:at\\s+least\\s+once\\s+)?every\\s+(\\d{1,4})\\s+chapters?(?:\\s+in\\s+(.+))?$", RegexOption.IGNORE_CASE)
    private val BEFORE_AFTER = Regex("^(before|after)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val IN = Regex("^in\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val ONLY_IN = Regex("^only\\s+in\\s+(.+)$", RegexOption.IGNORE_CASE)

    /** The placement headings, for messages. */
    const val HEADING_FORMS: String =
        "'Everywhere', 'In 2 and 4', 'Somewhere in 10 to 14', 'First in \"The Reckoning\"', 'Before 18', " +
            "'After \"The Wreck\"', 'In at least 4 chapters', 'In at most 1 chapter', 'Every 3 chapters in act 2'"

    /**
     * A placement heading in a Markdown book file (decision 1003), or null when [heading] is not one:
     * `Everywhere`, `In every chapter`, `In 2 and 4`, `In act 2`, `Somewhere in 10 to 14`,
     * `First in "The Reckoning"`, `Before 18`, `After "The Wreck"`, `In at least 4 chapters`,
     * `In at least 2 of act 2`, `In at most 1 chapter`, `Every 3 chapters in act 2 and act 3`.
     */
    fun placementHeading(heading: String): Placement? {
        val text = heading.trim().trimEnd(':').trim()
        if (text.isEmpty()) return null
        if (ChapterSelection.squash(text) in EVERYWHERE) return Placement.EVERYWHERE
        SOMEWHERE.matchEntire(text)?.let { m ->
            return Placement.Somewhere(selection(m.groupValues[1]))
        }
        FIRST_IN.matchEntire(text)?.let { return Placement.FirstIn(ChapterSelection(it.groupValues[1].trim())) }
        AT_LEAST.matchEntire(text)?.let { m -> return Placement.AtLeast(m.groupValues[1].toInt(), selection(m.groupValues[2])) }
        AT_MOST.matchEntire(text)?.let { m -> return Placement.AtMost(m.groupValues[1].toInt(), selection(m.groupValues[2])) }
        EVERY.matchEntire(text)?.let { m -> return Placement.Every(m.groupValues[1].toInt(), selection(m.groupValues[2])) }
        BEFORE_AFTER.matchEntire(text)?.let { return Placement.Each(ChapterSelection(text)) }
        ONLY_IN.matchEntire(text)?.let { return Placement.Each(ChapterSelection(it.groupValues[1].trim())) }
        IN.matchEntire(text)?.let { return Placement.Each(ChapterSelection(it.groupValues[1].trim())) }
        return null
    }

    private fun selection(text: String): ChapterSelection =
        if (text.isBlank()) ChapterSelection.ALL else ChapterSelection(text.trim())

    /** The YAML keys of a placed item, besides `text`. */
    val PLACEMENT_KEYS: List<String> = listOf("in", "somewhere_in", "first_in", "before", "after", "at_least", "at_most", "every")

    /**
     * The placement of a YAML option map (`{text: …, in: [2, 4]}`) from its keys other than `text`, given as
     * key → selection text or count (lists already joined by [joinList]).
     */
    fun placementKeys(options: Map<String, String>): Parsed<Placement> {
        val where = listOf("in", "before", "after").filter { it in options }
        if (where.size > 1) {
            return Parsed.Bad("use only one of 'in', 'before' and 'after' (found ${where.joinToString(" and ") { "'$it'" }})")
        }
        val selection = when (where.singleOrNull()) {
            "in" -> ChapterSelection(options.getValue("in").trim())
            "before" -> ChapterSelection("before " + options.getValue("before").trim())
            "after" -> ChapterSelection("after " + options.getValue("after").trim())
            else -> ChapterSelection.ALL
        }
        val kinds = listOf("somewhere_in", "first_in", "at_least", "at_most", "every").filter { it in options }
        if (kinds.size > 1) return Parsed.Bad("use only one of ${kinds.joinToString(" and ") { "'$it'" }}")
        fun count(key: String): Parsed<Int> {
            val n = options.getValue(key).trim().toIntOrNull()
            return if (n == null || n < 1) Parsed.Bad("'$key' must be a whole number of at least 1") else Parsed.Ok(n)
        }
        return when (kinds.singleOrNull()) {
            null -> Parsed.Ok(Placement.Each(selection))
            "somewhere_in" -> if (where.isNotEmpty()) {
                Parsed.Bad("'somewhere_in' names its own chapters; leave out '${where.single()}'")
            } else {
                Parsed.Ok(Placement.Somewhere(ChapterSelection(options.getValue("somewhere_in").trim())))
            }
            "first_in" -> if (where.isNotEmpty()) {
                Parsed.Bad("'first_in' names its own chapter; leave out '${where.single()}'")
            } else {
                Parsed.Ok(Placement.FirstIn(ChapterSelection(options.getValue("first_in").trim())))
            }
            "at_least" -> when (val n = count("at_least")) {
                is Parsed.Ok -> Parsed.Ok(Placement.AtLeast(n.value, selection))
                is Parsed.Bad -> n
            }
            "at_most" -> when (val n = count("at_most")) {
                is Parsed.Ok -> Parsed.Ok(Placement.AtMost(n.value, selection))
                is Parsed.Bad -> n
            }
            else -> when (val n = count("every")) {
                is Parsed.Ok -> Parsed.Ok(Placement.Every(n.value, selection))
                is Parsed.Bad -> n
            }
        }
    }

    /**
     * Items of a YAML list joined into one selection: `[2, 4]` → `2, 4`. Items that contain a separator (`,`,
     * `;`, `&`, ` and `) are quoted, so `[2, "Salt and Iron"]` stays two items.
     */
    fun joinList(items: List<String>): String = items.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ") { item ->
        if (ChapterSelection.unquote(item) == null && ChapterSelection.splitList(item).size > 1) "\"$item\"" else item
    }

    /** The target kind a key names (`words`, `chapter words`, `Chapters:`), or null. Phrases are quoted instead. */
    fun targetKind(key: String): TargetKind? = when (ChapterSelection.squash(key)) {
        "words", "wordcount", "totalwords", "booklength", "length" -> TargetKind.WORDS
        "chapters", "chaptercount", "numberofchapters" -> TargetKind.CHAPTERS
        "chapterwords", "wordsperchapter", "chapterlength", "chapterwordcount" -> TargetKind.CHAPTER_WORDS
        else -> null
    }

    /** The target names, for messages. */
    const val TARGET_NAMES: String = "words, chapters, chapter words, or a \"quoted phrase\""
}
