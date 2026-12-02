package ie.stu.arbiter.cli.output

import java.nio.charset.Charset
import java.nio.charset.CharsetEncoder

/**
 * Folds typographic characters a terminal cannot show into plain ones, so a Windows console on an old code page
 * shows `"Alice"` rather than `?Alice?` (decision 0852). Characters the [charset] can encode are left alone, and
 * characters with no plain equivalent become `?` exactly as the console would have shown them.
 *
 * Only text meant for people goes through this. JSON is never folded: it is written as UTF-8 when redirected.
 */
class TextFolding(charset: Charset) {
    private val encoder: CharsetEncoder = charset.newEncoder()

    /** [text] with every character [charset] cannot encode replaced by its plain equivalent. */
    fun fold(text: String): String {
        if (encoder.canEncode(text)) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val chars = Character.toChars(cp)
            val s = String(chars)
            out.append(if (encoder.canEncode(s)) s else replacement(cp))
            i += chars.size
        }
        return out.toString()
    }

    private fun replacement(cp: Int): String = when (cp) {
        0x2018, 0x2019, 0x201A, 0x201B, 0x2032, 0x02BC, 0xFF07 -> "'"
        0x201C, 0x201D, 0x201E, 0x201F, 0x2033, 0x00AB, 0x00BB, 0xFF02 -> "\""
        0x2010, 0x2011, 0x2012, 0x2013, 0x2212, 0xFE63, 0xFF0D -> "-"
        0x2014, 0x2015 -> "--"
        0x2026 -> "..."
        0x00A0, 0x2002, 0x2003, 0x2007, 0x2009, 0x200A, 0x202F, 0x205F, 0x3000 -> " "
        0x200B, 0x200C, 0x200D, 0x2060, 0xFEFF, 0x00AD -> ""
        0x2022, 0x00B7 -> "*"
        0x2192 -> "->"
        0x2190 -> "<-"
        0x2713, 0x2714 -> "v"
        0x2717, 0x2718 -> "x"
        else -> "?"
    }

    companion object {
        /** A folding for [charset], or null when [charset] is null or can encode everything (UTF-8/16/32). */
        fun forCharset(charset: Charset?): TextFolding? =
            charset?.takeUnless { it.name().uppercase().startsWith("UTF") }?.let(::TextFolding)
    }
}
