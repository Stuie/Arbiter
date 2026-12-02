package ie.stu.arbiter.llm

import kotlin.math.ceil

/**
 * Estimates how many tokens a prompt uses without running the model's tokenizer.
 *
 * The Ollama client sizes its context window (`num_ctx`) from this estimate (plan F01), so implementations
 * must over-estimate rather than under-estimate: a prompt that is larger than its window is silently cut by
 * Ollama (decision 0401).
 */
interface TokenEstimator {
    /** Estimated tokens for [text] on its own, with no chat-template overhead. Never negative. */
    fun estimateText(text: String): Int

    /**
     * Estimated prompt tokens for [request]: the system and user messages plus chat-template overhead.
     * The response schema is not counted: Ollama applies it as a grammar, not as prompt text (measured in
     * decision 0400).
     */
    fun estimatePrompt(request: LlmRequest): Int
}

/**
 * The default [TokenEstimator]: a deliberately conservative count by character class (decision 0404).
 *
 * The text is split into runs of one character class, and each run is costed as follows:
 * - Latin letters (ASCII and accented, U+00C0–U+024F): one token per 4 letters, rounded up per run.
 *   An English word is usually one token, so this over-counts ordinary prose.
 * - ASCII digits: one token per 3 digits, rounded up per run (the GPT-family tokenizers split numbers into
 *   groups of up to three digits).
 * - Whitespace: free when it is a single space (it merges into the next word); one token for a longer run
 *   or a run containing a line break.
 * - Han, Hiragana, Katakana and Hangul: 1.25 tokens per character.
 * - Other letters (Cyrillic, Greek, Arabic, Devanagari, …): one token per 2 letters, rounded up per run.
 * - Characters outside the Basic Multilingual Plane (emoji, rare Han): 3 tokens each.
 * - Anything else (punctuation, curly quotes, dashes, symbols, combining marks): one token each.
 *
 * The total is multiplied by [SAFETY_FACTOR]. [estimatePrompt] adds [MESSAGE_OVERHEAD] per message and
 * [TEMPLATE_OVERHEAD] per request for the chat template (gpt-oss's template alone is 67 tokens).
 *
 * Measured against gpt-oss:20b on Ollama 0.35.1, the text estimate (before the safety factor) was 1.38× the
 * real count for English prose, 1.19× for French, 1.17× for Chinese, 1.33× for text with emoji and 1.11× for
 * digit- and symbol-heavy text (decision 0404).
 */
object ConservativeTokenEstimator : TokenEstimator {
    /** Multiplier applied to the per-class count. */
    const val SAFETY_FACTOR: Double = 1.1

    /** Tokens added per message for role markers and separators. */
    const val MESSAGE_OVERHEAD: Int = 16

    /** Tokens added per request for the chat template (system preamble, reasoning header, generation prompt). */
    const val TEMPLATE_OVERHEAD: Int = 256

    override fun estimateText(text: String): Int {
        if (text.isEmpty()) return 0
        var tokens = 0.0
        var runClass: CharClass? = null
        var runLength = 0
        var runHasNewline = false

        fun flush() {
            val cls = runClass ?: return
            tokens += cls.cost(runLength, runHasNewline)
        }

        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val cls = classify(cp)
            if (cls != runClass) {
                flush()
                runClass = cls
                runLength = 0
                runHasNewline = false
            }
            runLength++
            if (cp == '\n'.code || cp == '\r'.code) runHasNewline = true
            i += Character.charCount(cp)
        }
        flush()
        return ceil(tokens * SAFETY_FACTOR).toInt()
    }

    override fun estimatePrompt(request: LlmRequest): Int {
        var total = TEMPLATE_OVERHEAD.toLong()
        request.system?.let { total += MESSAGE_OVERHEAD + estimateText(it) }
        total += MESSAGE_OVERHEAD + estimateText(request.user)
        return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private enum class CharClass {
        LATIN_LETTER {
            override fun cost(length: Int, hasNewline: Boolean) = ceilDiv(length, 4)
        },
        DIGIT {
            override fun cost(length: Int, hasNewline: Boolean) = ceilDiv(length, 3)
        },
        WHITESPACE {
            override fun cost(length: Int, hasNewline: Boolean) = if (hasNewline || length > 1) 1.0 else 0.0
        },
        CJK {
            override fun cost(length: Int, hasNewline: Boolean) = 1.25 * length
        },
        OTHER_LETTER {
            override fun cost(length: Int, hasNewline: Boolean) = ceilDiv(length, 2)
        },
        SUPPLEMENTARY {
            override fun cost(length: Int, hasNewline: Boolean) = 3.0 * length
        },
        SYMBOL {
            override fun cost(length: Int, hasNewline: Boolean) = 1.0 * length
        };

        abstract fun cost(length: Int, hasNewline: Boolean): Double
    }

    private fun ceilDiv(length: Int, per: Int): Double = ((length + per - 1) / per).toDouble()

    private fun classify(cp: Int): CharClass = when {
        cp >= Character.MIN_SUPPLEMENTARY_CODE_POINT -> CharClass.SUPPLEMENTARY
        cp in '0'.code..'9'.code -> CharClass.DIGIT
        Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> CharClass.WHITESPACE
        Character.isLetter(cp) && (cp < 0x80 || cp in 0xC0..0x24F) -> CharClass.LATIN_LETTER
        isCjk(cp) -> CharClass.CJK
        Character.isLetter(cp) -> CharClass.OTHER_LETTER
        else -> CharClass.SYMBOL
    }

    private fun isCjk(cp: Int): Boolean = when (Character.UnicodeScript.of(cp)) {
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL -> true
        else -> false
    }
}
