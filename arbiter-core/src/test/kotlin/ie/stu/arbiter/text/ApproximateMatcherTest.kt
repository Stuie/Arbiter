package ie.stu.arbiter.text

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApproximateMatcherTest {

    @Test
    fun `exact substring has distance zero`() {
        val m = assertNotNull(ApproximateMatcher.bestMatch("cat", "the cat sat", 1))
        assertEquals(ApproximateMatcher.Match(4, 7, 0), m)
    }

    @Test
    fun `one substitution, insertion or deletion is found`() {
        assertEquals(1, ApproximateMatcher.bestMatch("kitten", "a sitten here", 1)?.distance)
        assertEquals(1, ApproximateMatcher.bestMatch("kitten", "a kiten here", 1)?.distance)
        assertEquals(1, ApproximateMatcher.bestMatch("kitten", "a kittten here", 1)?.distance)
        val m = assertNotNull(ApproximateMatcher.bestMatch("kitten", "a kiten here", 1))
        assertEquals("kiten", "a kiten here".substring(m.start, m.end))
    }

    @Test
    fun `matches beyond the bound are not returned`() {
        assertNull(ApproximateMatcher.bestMatch("kitten", "a mitt here", 1))
        assertNull(ApproximateMatcher.bestMatch("", "anything", 3))
    }

    @Test
    fun `agrees with a brute-force edit distance on random inputs`() {
        val random = Random(7)
        repeat(300) {
            val alphabet = "abc"
            val pattern = String(CharArray(random.nextInt(1, 7)) { alphabet[random.nextInt(3)] })
            val text = String(CharArray(random.nextInt(0, 15)) { alphabet[random.nextInt(3)] })
            val k = random.nextInt(0, 4)
            var bruteBest = Int.MAX_VALUE
            for (s in 0 until text.length) for (e in s + 1..text.length) bruteBest = minOf(bruteBest, distance(pattern, text.substring(s, e)))
            val m = ApproximateMatcher.bestMatch(pattern, text, k)
            if (bruteBest <= k) {
                assertNotNull(m, "pattern=$pattern text=$text k=$k")
                assertEquals(bruteBest, m.distance, "pattern=$pattern text=$text k=$k")
                assertEquals(m.distance, distance(pattern, text.substring(m.start, m.end)), "span of $m")
                assertTrue(m.start < m.end, "empty span $m")
            } else {
                assertNull(m, "pattern=$pattern text=$text k=$k")
            }
        }
    }

    private fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        return d[a.length][b.length]
    }
}
