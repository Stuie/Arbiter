package ie.stu.arbiter.text

/**
 * Approximate substring search: finds the substring of a text with the smallest edit (Levenshtein) distance to a
 * pattern, if that distance is at most a bound.
 *
 * Sellers' dynamic programme (free start in the text) with Ukkonen's cut-off, so the expected cost is about
 * `O(maxDistance × text.length)` rather than `O(pattern.length × text.length)`.
 */
internal object ApproximateMatcher {

    /** A match: `text[start, end)` is within [distance] edits of the pattern. */
    data class Match(val start: Int, val end: Int, val distance: Int)

    /**
     * The best match of [pattern] in [text] with at most [maxDistance] edits, or null. Only non-empty substrings
     * are matched (so an empty [text] never matches). Ties keep the match that ends first.
     */
    fun bestMatch(pattern: String, text: String, maxDistance: Int): Match? {
        val m = pattern.length
        if (m == 0 || maxDistance < 0) return null
        val k = minOf(maxDistance, m)
        val outside = k + 1
        // Column j of the DP: cost[i] = least edits turning pattern[0, i) into a substring of text ending at j;
        // start[i] = where that substring starts.
        val cost = IntArray(m + 1) { it }
        val start = IntArray(m + 1)
        var lastActive = k // largest row whose cost is <= k
        var best: Match? = null
        for (j in 1..text.length) {
            val tc = text[j - 1]
            var diag = cost[0]
            var diagStart = start[0]
            cost[0] = 0
            start[0] = j
            val limit = minOf(lastActive + 1, m)
            for (i in 1..limit) {
                val left = if (i <= lastActive) cost[i] else outside
                val leftStart = start[i]
                var value = diag + if (pattern[i - 1] == tc) 0 else 1
                var from = diagStart
                val up = cost[i - 1] + 1
                if (up < value) {
                    value = up
                    from = start[i - 1]
                }
                if (left + 1 < value) {
                    value = left + 1
                    from = leftStart
                }
                diag = left
                diagStart = leftStart
                cost[i] = value
                start[i] = from
            }
            lastActive = limit
            while (lastActive > 0 && cost[lastActive] > k) lastActive--
            if (lastActive == m) {
                val d = cost[m]
                if (best == null || d < best.distance) best = Match(start[m], j, d)
            }
        }
        return best
    }
}
