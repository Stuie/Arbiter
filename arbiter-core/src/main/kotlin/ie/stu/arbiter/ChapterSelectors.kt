package ie.stu.arbiter

import ie.stu.arbiter.ingest.ChapterRef

/**
 * Resolves the chapter selectors authors type (CLI `verify 3`, `watch "The Ferry"`, a GUI search box) to chapters
 * (plan §5, decision 0804).
 *
 * Each selector is tried, in this order, as:
 * 1. a chapter id, exactly;
 * 2. a chapter id, ignoring case;
 * 3. an order number, when it is all digits (`3` is the third chapter in reading order);
 * 4. a title or display name (`Chapter 3`, `Prologue`), ignoring case and surrounding spaces.
 *
 * The first rule that matches anything decides. A rule matching more than one chapter is ambiguous.
 */
object ChapterSelectors {

    /**
     * The chapters [selectors] name, in reading order without duplicates; every chapter when [selectors] is empty.
     *
     * @param chapters the manuscript's chapters in reading order.
     * @throws ConfigException when a selector matches no chapter or several (the message lists the candidates).
     */
    fun select(chapters: List<ChapterRef>, selectors: List<String>): List<ChapterRef> {
        if (selectors.isEmpty()) return chapters
        val chosen = selectors.map { resolve(chapters, it) }.toSet()
        return chapters.filter { it in chosen }
    }

    /**
     * The one chapter [selector] names.
     *
     * @throws ConfigException when it matches no chapter or several.
     */
    fun resolve(chapters: List<ChapterRef>, selector: String): ChapterRef {
        val wanted = selector.trim()
        if (wanted.isEmpty()) throw ConfigException("An empty chapter selector matches nothing")
        val rules: List<(ChapterRef) -> Boolean> = listOf(
            { it.id == wanted },
            { it.id.equals(wanted, ignoreCase = true) },
            { wanted.all(Char::isDigit) && it.order == wanted.toIntOrNull() },
            { it.title?.trim()?.equals(wanted, ignoreCase = true) == true || it.displayName.equals(wanted, ignoreCase = true) },
        )
        for (rule in rules) {
            val matches = chapters.filter(rule)
            when {
                matches.size == 1 -> return matches.single()
                matches.size > 1 -> throw ConfigException(
                    "Chapter '$wanted' is ambiguous; it matches ${matches.size} chapters: ${list(matches)}. " +
                        "Use the chapter id instead.",
                )
            }
        }
        throw ConfigException(
            "No chapter matches '$wanted'. " +
                if (chapters.isEmpty()) "The manuscript has no chapters." else "Chapters: ${list(chapters)}",
        )
    }

    /** `order: id (display name)` for each chapter, comma-separated. */
    fun list(chapters: List<ChapterRef>): String =
        chapters.joinToString(", ") { "${it.order}: ${it.id} (${it.displayName})" }
}
