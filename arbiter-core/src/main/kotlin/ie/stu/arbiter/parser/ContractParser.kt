package ie.stu.arbiter.parser

import com.charleskorn.kaml.EmptyYamlDocumentException
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlScalar
import ie.stu.arbiter.ContractParseException
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath

/**
 * Parses YAML contract files into a list of Contract objects.
 *
 * The parser recursively traverses the YAML tree and extracts all leaf strings
 * as individual contracts, preserving their hierarchical paths.
 */
object ContractParser {

    private val yaml = Yaml.default

    /**
     * Parse YAML content into a list of contracts.
     *
     * @param yamlContent The raw YAML content to parse
     * @return A list of Contract objects extracted from the YAML
     * @throws ContractParseException if the YAML is malformed
     */
    fun parse(yamlContent: String): List<Contract> {
        // Handle empty or blank content
        if (yamlContent.isBlank()) {
            return emptyList()
        }

        return try {
            val root = yaml.parseToYamlNode(yamlContent)
            val contracts = mutableListOf<Contract>()

            if (root is YamlMap) {
                for ((key, value) in root.entries) {
                    val keyName = (key as YamlScalar).content
                    val category = ContractCategory.fromYamlKey(keyName)
                    extractContracts(value, keyName, category, contracts)
                }
            }

            contracts
        } catch (e: EmptyYamlDocumentException) {
            // Empty YAML documents are valid - just return empty list
            emptyList()
        } catch (e: Exception) {
            throw ContractParseException("Failed to parse contracts YAML: ${e.message}", e)
        }
    }

    /**
     * Recursively extract contracts from a YAML node.
     */
    private fun extractContracts(
        node: YamlNode,
        currentPath: String,
        category: ContractCategory,
        contracts: MutableList<Contract>
    ) {
        when (node) {
            is YamlScalar -> {
                // Leaf string - this is a contract
                contracts.add(
                    Contract(
                        path = ContractPath(currentPath),
                        description = node.content,
                        category = category
                    )
                )
            }

            is YamlMap -> {
                for ((key, value) in node.entries) {
                    val keyName = (key as YamlScalar).content
                    extractContracts(value, "$currentPath.$keyName", category, contracts)
                }
            }

            is YamlList -> {
                node.items.forEachIndexed { index, item ->
                    when (item) {
                        is YamlScalar -> {
                            // List of strings (e.g., must_occur list)
                            contracts.add(
                                Contract(
                                    path = ContractPath("$currentPath[$index]"),
                                    description = item.content,
                                    category = category
                                )
                            )
                        }

                        is YamlMap -> {
                            // List of maps (e.g., [{name: "..."}, {trait: "..."}])
                            for ((key, value) in item.entries) {
                                val keyName = (key as YamlScalar).content
                                extractContracts(value, "$currentPath.$keyName", category, contracts)
                            }
                        }

                        else -> {
                            extractContracts(item, "$currentPath[$index]", category, contracts)
                        }
                    }
                }
            }

            else -> {
                // Ignore other node types (null, etc.)
            }
        }
    }
}
