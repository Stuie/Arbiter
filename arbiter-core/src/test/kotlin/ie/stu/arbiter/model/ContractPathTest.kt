package ie.stu.arbiter.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ContractPathTest {

    @Test
    fun `segments splits on dots`() {
        val path = ContractPath("must_establish.protagonist.name")

        assertEquals(listOf("must_establish", "protagonist", "name"), path.segments)
    }

    @Test
    fun `segments returns single element for path without dots`() {
        val path = ContractPath("simple")

        assertEquals(listOf("simple"), path.segments)
    }

    @Test
    fun `leaf returns last segment`() {
        val path = ContractPath("must_establish.protagonist.name")

        assertEquals("name", path.leaf)
    }

    @Test
    fun `leaf returns full value for single segment path`() {
        val path = ContractPath("simple")

        assertEquals("simple", path.leaf)
    }

    @Test
    fun `toString returns the value`() {
        val path = ContractPath("must_occur[0]")

        assertEquals("must_occur[0]", path.toString())
    }

    @Test
    fun `value property returns original string`() {
        val original = "must_establish.world.detail"
        val path = ContractPath(original)

        assertEquals(original, path.value)
    }

    @Test
    fun `paths with array indices work correctly`() {
        val path = ContractPath("must_occur[0].detail")

        assertEquals(listOf("must_occur[0]", "detail"), path.segments)
        assertEquals("detail", path.leaf)
    }

    @Test
    fun `empty path has empty value`() {
        val path = ContractPath("")

        assertEquals("", path.value)
        assertEquals(listOf(""), path.segments)
        assertEquals("", path.leaf)
    }

    @Test
    fun `paths with nested dots are split correctly`() {
        val path = ContractPath("a.b.c.d.e")

        assertEquals(5, path.segments.size)
        assertEquals("a", path.segments[0])
        assertEquals("e", path.segments[4])
        assertEquals("e", path.leaf)
    }

    @Test
    fun `equality works for identical paths`() {
        val path1 = ContractPath("must_establish.protagonist.name")
        val path2 = ContractPath("must_establish.protagonist.name")

        assertEquals(path1, path2)
        assertEquals(path1.hashCode(), path2.hashCode())
    }
}
