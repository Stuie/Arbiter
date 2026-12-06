package ie.stu.arbiter.contracts

import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath

/**
 * Checks a chapter's contracts for problems the parsers cannot see (plan §4 CON item 5; decision 0306). Pure: it
 * reads only the contracts. Each warning names the contract path and carries the contract's file and line.
 *
 * | Check | Severity |
 * |---|---|
 * | Duplicate path (sets not built by this package's sources) | ERROR |
 * | Empty description | WARNING |
 * | Same description as an earlier contract (ignoring case, spacing and end punctuation) | WARNING |
 * | `must_not` phrased as a goal to meet (`Keep …`, `Show …`, `… should …`) | WARNING |
 * | Fewer than [minWords] or more than [maxWords] words (not for `outline`, which is terse by nature) | INFO |
 *
 * @property minWords descriptions with fewer words are flagged as very short.
 * @property maxWords descriptions with more words are flagged as very long.
 */
class ContractLinter(
    val minWords: Int = DEFAULT_MIN_WORDS,
    val maxWords: Int = DEFAULT_MAX_WORDS,
) {
    init {
        require(minWords >= 0 && maxWords >= minWords) { "Need 0 <= minWords <= maxWords" }
    }

    /** Lints the contracts of [set]. */
    fun lint(set: ContractSet): List<ContractWarning> = lint(set.contracts)

    /** Lints [contracts], in order. */
    fun lint(contracts: List<Contract>): List<ContractWarning> {
        val out = ArrayList<ContractWarning>()
        val paths = HashMap<ContractPath, Contract>()
        val descriptions = HashMap<String, Contract>()
        for (contract in contracts) {
            fun warn(message: String, severity: Severity) {
                out += ContractWarning("${contract.path}: $message", severity, contract.origin?.file, contract.origin?.line)
            }

            val first = paths.putIfAbsent(contract.path, contract)
            if (first != null) {
                out += ContractMerger.duplicate(contract, first)
                continue
            }
            val text = contract.description.trim()
            if (text.isEmpty()) {
                warn("empty description; there is nothing to verify", Severity.WARNING)
                continue
            }
            descriptions.putIfAbsent(normalize(text), contract)?.let { earlier ->
                warn("same requirement as ${earlier.path} (${ContractMerger.where(earlier.origin)})", Severity.WARNING)
            }
            if (contract.category == ContractCategory.MUST_NOT && readsAsGoal(text)) {
                warn(
                    "reads like a goal to meet, but must_not lists what must NOT appear in the chapter. Describe the " +
                        "thing to avoid (e.g. 'Exposition dump about the war') or start with 'No …'",
                    Severity.WARNING,
                )
            }
            if (contract.comparison?.see == null && contract.category != ContractCategory.ACROSS) {
                MENTIONS_CHAPTER.find(text)?.let { m ->
                    warn(
                        "mentions ${m.value}, but the model reads only this chapter. To compare with it, add " +
                            "'(see ${m.groupValues[1]})' to the item (YAML: 'see: ${m.groupValues[1]}')",
                        Severity.INFO,
                    )
                }
            }
            if (contract.category != ContractCategory.OUTLINE) {
                val words = countWords(text)
                if (words < minWords) {
                    warn(
                        "very short ($words word${if (words == 1) "" else "s"}); a fuller description helps the " +
                            "model judge it",
                        Severity.INFO,
                    )
                } else if (words > maxWords) {
                    warn("very long ($words words); consider splitting it into separate contracts", Severity.INFO)
                }
            }
        }
        return out
    }

    companion object {
        /** "chapter 2", "Chapter 12": a reference to another chapter the model will not see (decision 1010). */
        private val MENTIONS_CHAPTER = Regex("\\bchapter\\s+(\\d{1,3})\\b", RegexOption.IGNORE_CASE)

        /** Default minimum word count before a description is flagged as very short. */
        const val DEFAULT_MIN_WORDS: Int = 3

        /** Default maximum word count before a description is flagged as very long. */
        const val DEFAULT_MAX_WORDS: Int = 60

        private val WORD = Regex("[\\p{L}\\p{N}]+(?:['’\\-][\\p{L}\\p{N}]+)*")
        private val SPACES = Regex("\\s+")

        /** Openers that state the thing to avoid: fine for must_not. */
        private val NEGATIVE = setOf("no", "not", "never", "avoid", "avoiding", "don't", "dont", "without", "nothing", "none", "nor")

        /**
         * Imperative openers of craft goals. Event verbs (`reveal`, `introduce`, `include`) are deliberately absent:
         * "Reveal the killer" under must_not correctly means the reveal must not happen.
         */
        private val GOAL_OPENERS = setOf(
            "keep", "maintain", "ensure", "show", "make", "use", "stay", "remain", "focus", "ground", "convey",
            "emphasize", "emphasise", "highlight", "preserve", "retain", "provide", "deliver", "earn", "be",
            "always", "establish", "build",
        )
        private val MODALS = setOf("should", "must", "shall")

        /** Words that negate the verb right before them ("must not", "make no mention"). */
        private val DIRECT_NEGATION = setOf("no", "not", "never", "nothing", "none")

        /** Number of words in [text] (letters/digits, allowing inner apostrophes and hyphens). */
        fun countWords(text: String): Int = WORD.findAll(text).count()

        private fun normalize(text: String): String =
            text.lowercase().replace(SPACES, " ").trim().trimEnd('.', '!', '?', ';', ':', ',').trim()

        /** True when a must_not description reads like a goal rather than the thing to avoid. */
        internal fun readsAsGoal(text: String): Boolean {
            val words = WORD.findAll(text.lowercase().replace('’', '\'')).map { it.value }.toList()
            if (words.isEmpty() || words[0] in NEGATIVE) return false
            // "Make no mention of …" is fine; "Show, don't tell" is still a goal.
            if (words[0] in GOAL_OPENERS) return words.getOrNull(1) !in DIRECT_NEGATION
            for (i in words.indices) {
                val next = words.getOrNull(i + 1)
                if (words[i] in MODALS && next !in NEGATIVE) return true
                if ((words[i] == "need" || words[i] == "needs") && next == "to") return true
            }
            return false
        }
    }
}
