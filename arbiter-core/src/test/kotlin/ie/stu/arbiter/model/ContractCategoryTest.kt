package ie.stu.arbiter.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ContractCategoryTest {

    @Test
    fun `fromKey parses must_establish`() {
        assertEquals(ContractCategory.MUST_ESTABLISH, ContractCategory.fromKey("must_establish"))
    }

    @Test
    fun `fromKey parses must_occur`() {
        assertEquals(ContractCategory.MUST_OCCUR, ContractCategory.fromKey("must_occur"))
    }

    @Test
    fun `fromKey parses must_achieve`() {
        assertEquals(ContractCategory.MUST_ACHIEVE, ContractCategory.fromKey("must_achieve"))
    }

    @Test
    fun `fromKey parses must_not`() {
        assertEquals(ContractCategory.MUST_NOT, ContractCategory.fromKey("must_not"))
    }

    @Test
    fun `fromKey parses state_after`() {
        assertEquals(ContractCategory.STATE_AFTER, ContractCategory.fromKey("state_after"))
    }

    @Test
    fun `fromKey parses outline`() {
        assertEquals(ContractCategory.OUTLINE, ContractCategory.fromKey("outline"))
    }

    @Test
    fun `fromKey returns null for unknown keys instead of a silent fallback`() {
        assertNull(ContractCategory.fromKey("unknown_category"))
        assertNull(ContractCategory.fromKey(""))
        assertNull(ContractCategory.fromKey("random"))
    }

    @Test
    fun `fromKey is exact and case-sensitive`() {
        assertNull(ContractCategory.fromKey("MUST_NOT"))
        assertNull(ContractCategory.fromKey("must not"))
        assertNull(ContractCategory.fromKey(" must_not"))
    }

    @Test
    fun `every key round-trips through fromKey`() {
        ContractCategory.entries.forEach { assertEquals(it, ContractCategory.fromKey(it.key)) }
    }

    @Test
    fun `all category enum values are distinct`() {
        val categories = ContractCategory.entries
        assertEquals(7, categories.size)
        assertEquals(categories.toSet().size, categories.size)
        assertEquals(categories.size, categories.map { it.key }.toSet().size)
    }
}
