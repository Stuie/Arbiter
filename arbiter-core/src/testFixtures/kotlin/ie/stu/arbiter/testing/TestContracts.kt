package ie.stu.arbiter.testing

import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.ContractScope

/**
 * Builds [Contract]s and [ContractSet]s for tests.
 *
 * ```kotlin
 * val set = TestContracts.set(
 *     TestContracts.contract("must_occur[0]", "Renick finds the forged letter"),
 *     TestContracts.contract("must_not[0]", "No exposition dump", ContractCategory.MUST_NOT),
 * )
 * ```
 */
object TestContracts {

    /** A contract; the category defaults to the one named by the path's first segment, else MUST_OCCUR. */
    fun contract(
        path: String,
        description: String = "Requirement for $path",
        category: ContractCategory = categoryFor(path),
        scope: ContractScope = ContractScope.Chapter,
        origin: ContractOrigin? = ContractOrigin(ContractFormat.API),
    ): Contract = Contract(ContractPath(path), description, category, scope, origin)

    /** A set of [contracts] with optional [warnings]; sources default to `["test"]`. */
    fun set(
        vararg contracts: Contract,
        warnings: List<ContractWarning> = emptyList(),
        sources: List<String> = listOf("test"),
    ): ContractSet = ContractSet(contracts.toList(), warnings, sources)

    /** One contract of each category, with distinct paths. */
    fun oneOfEach(): ContractSet = set(
        *ContractCategory.entries.map { contract("${it.key}[0]", "A ${it.key} requirement", it) }.toTypedArray()
    )

    private fun categoryFor(path: String): ContractCategory =
        ContractCategory.fromKey(path.substringBefore('.').substringBefore('[')) ?: ContractCategory.MUST_OCCUR
}
