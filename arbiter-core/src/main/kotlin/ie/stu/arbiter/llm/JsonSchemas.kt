package ie.stu.arbiter.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Adapts the verifier's JSON Schema to what each backend's structured-output mode accepts (decisions 0408 and 0410).
 * The caller still validates the reply, so dropping a constraint here never lets a bad answer through.
 */
internal object JsonSchemas {
    /** Keywords Anthropic structured outputs reject (numeric, string-length and complex array constraints). */
    private val ANTHROPIC_UNSUPPORTED = setOf(
        "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum", "multipleOf",
        "minLength", "maxLength", "pattern",
        "minItems", "maxItems", "uniqueItems", "contains", "minContains", "maxContains",
        "minProperties", "maxProperties", "patternProperties", "propertyNames",
    )

    /** Keys whose value is an object of named sub-schemas. */
    private val SCHEMA_MAPS = setOf("properties", "\$defs", "definitions")

    /** Keys whose value is one sub-schema. */
    private val SCHEMA_VALUES = setOf("items", "not", "additionalItems", "if", "then", "else")

    /** Keys whose value is a list of sub-schemas. */
    private val SCHEMA_LISTS = setOf("anyOf", "allOf", "oneOf", "prefixItems")

    /**
     * The schema for Anthropic `output_config.format`: every object schema gets `additionalProperties: false`,
     * unsupported constraint keywords are removed, and `oneOf` becomes `anyOf`.
     */
    fun forAnthropic(schema: JsonObject): JsonObject = transform(schema)

    /**
     * True when [schema] meets OpenAI strict structured-output rules: every object schema sets
     * `additionalProperties: false` and lists all of its properties in `required`.
     */
    fun isOpenAiStrictCompatible(schema: JsonObject): Boolean = strictOk(schema)

    private fun transform(node: JsonObject): JsonObject {
        val out = LinkedHashMap<String, JsonElement>()
        for ((key, value) in node) {
            if (key in ANTHROPIC_UNSUPPORTED) continue
            val newKey = if (key == "oneOf") "anyOf" else key
            out[newKey] = when {
                key in SCHEMA_MAPS && value is JsonObject -> JsonObject(value.mapValues { (_, v) -> transformElement(v) })
                key in SCHEMA_VALUES -> transformElement(value)
                key in SCHEMA_LISTS && value is JsonArray -> JsonArray(value.map { transformElement(it) })
                else -> value
            }
        }
        if (isObjectSchema(node)) out["additionalProperties"] = JsonPrimitive(false)
        return JsonObject(out)
    }

    private fun transformElement(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> transform(element)
        is JsonArray -> JsonArray(element.map { transformElement(it) })
        else -> element
    }

    private fun strictOk(node: JsonObject): Boolean {
        if (isObjectSchema(node)) {
            val additional = (node["additionalProperties"] as? JsonPrimitive)?.booleanOrNull
            if (additional != false) return false
            val properties = (node["properties"] as? JsonObject)?.keys.orEmpty()
            val required = (node["required"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty()
            if (!required.containsAll(properties)) return false
        }
        return node.entries.all { (key, value) ->
            when {
                key in SCHEMA_MAPS && value is JsonObject -> value.values.all { it !is JsonObject || strictOk(it) }
                key in SCHEMA_VALUES -> value !is JsonObject || strictOk(value)
                key in SCHEMA_LISTS && value is JsonArray -> value.all { it !is JsonObject || strictOk(it) }
                else -> true
            }
        }
    }

    private fun isObjectSchema(node: JsonObject): Boolean {
        val type = node["type"]
        val typed = when (type) {
            is JsonPrimitive -> type.contentOrNull == "object"
            is JsonArray -> type.any { (it as? JsonPrimitive)?.contentOrNull == "object" }
            else -> false
        }
        return typed || (type == null && node["properties"] is JsonObject)
    }
}
