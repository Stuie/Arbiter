package ie.stu.arbiter.contracts

import com.charleskorn.kaml.EmptyYamlDocumentException
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlException
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlScalar
import ie.stu.arbiter.ContractParseException
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.model.ContractPath

/**
 * Parses YAML contract files into a list of [Contract]s.
 *
 * The parser recursively traverses the YAML tree and extracts all leaf strings as individual contracts,
 * preserving their hierarchical paths. Each contract's [ContractOrigin] records the file and line.
 *
 * Phase 1: moved from `parser/ContractParser.kt` with v1 behaviour unchanged, including two known bugs the
 * CON workstream fixes: list-of-maps items can produce duplicate paths (F06), and unknown top-level keys
 * silently become MUST_ACHIEVE (F11).
 */
object YamlContractParser {

    private val yaml = Yaml.default

    /**
     * Parse YAML content into a list of contracts.
     *
     * @param yamlContent the raw YAML content to parse
     * @param file display path of the file, recorded in each contract's origin and in errors
     * @return the contracts extracted from the YAML, in document order (empty for a blank document)
     * @throws ContractParseException if the YAML is malformed
     */
    fun parse(yamlContent: String, file: String? = null): List<Contract> {
        if (yamlContent.isBlank()) {
            return emptyList()
        }
        val where = if (file != null) " in $file" else ""

        return try {
            val root = yaml.parseToYamlNode(yamlContent)
            val contracts = mutableListOf<Contract>()

            if (root is YamlMap) {
                for ((key, value) in root.entries) {
                    val keyName = key.content
                    // v1 behaviour (F11, fixed by CON): unknown keys fall back to MUST_ACHIEVE.
                    val category = ContractCategory.fromKey(keyName) ?: ContractCategory.MUST_ACHIEVE
                    extractContracts(value, keyName, category, file, contracts)
                }
            }

            contracts
        } catch (e: EmptyYamlDocumentException) {
            emptyList()
        } catch (e: YamlException) {
            throw ContractParseException(
                "Failed to parse contracts YAML$where, line ${e.line}: ${e.message}",
                e,
                file,
                e.line,
            )
        } catch (e: Exception) {
            throw ContractParseException("Failed to parse contracts YAML$where: ${e.message}", e, file)
        }
    }

    private fun extractContracts(
        node: YamlNode,
        currentPath: String,
        category: ContractCategory,
        file: String?,
        contracts: MutableList<Contract>,
    ) {
        when (node) {
            is YamlScalar -> contracts.add(contract(currentPath, node, category, file))

            is YamlMap -> {
                for ((key, value) in node.entries) {
                    extractContracts(value, "$currentPath.${key.content}", category, file, contracts)
                }
            }

            is YamlList -> {
                node.items.forEachIndexed { index, item ->
                    when (item) {
                        // List of strings (e.g. a must_occur list)
                        is YamlScalar -> contracts.add(contract("$currentPath[$index]", item, category, file))

                        // List of maps (e.g. [{name: "..."}, {trait: "..."}]); v1 paths omit the index (F06).
                        is YamlMap -> {
                            for ((key, value) in item.entries) {
                                extractContracts(value, "$currentPath.${key.content}", category, file, contracts)
                            }
                        }

                        else -> extractContracts(item, "$currentPath[$index]", category, file, contracts)
                    }
                }
            }

            else -> {
                // Ignore other node types (null, tagged, etc.)
            }
        }
    }

    private fun contract(path: String, node: YamlScalar, category: ContractCategory, file: String?) = Contract(
        path = ContractPath(path),
        description = node.content,
        category = category,
        origin = ContractOrigin(ContractFormat.YAML, file, node.location.line),
    )
}
