package ie.stu.arbiter.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ContractCategoryTest {

    @Test
    fun `fromYamlKey parses must_establish`() {
        assertEquals(ContractCategory.MUST_ESTABLISH, ContractCategory.fromYamlKey("must_establish"))
    }

    @Test
    fun `fromYamlKey parses must_occur`() {
        assertEquals(ContractCategory.MUST_OCCUR, ContractCategory.fromYamlKey("must_occur"))
    }

    @Test
    fun `fromYamlKey parses must_achieve`() {
        assertEquals(ContractCategory.MUST_ACHIEVE, ContractCategory.fromYamlKey("must_achieve"))
    }

    @Test
    fun `fromYamlKey parses must_not`() {
        assertEquals(ContractCategory.MUST_NOT, ContractCategory.fromYamlKey("must_not"))
    }

    @Test
    fun `fromYamlKey parses state_after`() {
        assertEquals(ContractCategory.STATE_AFTER, ContractCategory.fromYamlKey("state_after"))
    }

    @Test
    fun `fromYamlKey defaults to MUST_ACHIEVE for unknown keys`() {
        assertEquals(ContractCategory.MUST_ACHIEVE, ContractCategory.fromYamlKey("unknown_category"))
        assertEquals(ContractCategory.MUST_ACHIEVE, ContractCategory.fromYamlKey(""))
        assertEquals(ContractCategory.MUST_ACHIEVE, ContractCategory.fromYamlKey("random"))
    }

    @Test
    fun `all category enum values are distinct`() {
        val categories = ContractCategory.entries
        assertEquals(5, categories.size)
        assertEquals(categories.toSet().size, categories.size)
    }
}
