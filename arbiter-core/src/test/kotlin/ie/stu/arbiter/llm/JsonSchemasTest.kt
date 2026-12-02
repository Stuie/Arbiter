package ie.stu.arbiter.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JsonSchemasTest {

    private fun schema(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `anthropic schemas close every object and drop unsupported constraints`() {
        val input = schema(
            """
            {"type":"object","properties":{
              "results":{"type":"array","minItems":1,"items":{"type":"object","properties":{
                "status":{"type":"string","enum":["satisfied","partial"]},
                "quote":{"type":"string","maxLength":400,"pattern":"^.+$"},
                "score":{"type":"number","minimum":0,"maximum":1},
                "extra":{"oneOf":[{"type":"string"},{"type":"null"}]}
              },"required":["status"]}}
            },"required":["results"],"${'$'}defs":{"note":{"properties":{"text":{"type":"string"}}}}}
            """,
        )
        val expected = schema(
            """
            {"type":"object","properties":{
              "results":{"type":"array","items":{"type":"object","properties":{
                "status":{"type":"string","enum":["satisfied","partial"]},
                "quote":{"type":"string"},
                "score":{"type":"number"},
                "extra":{"anyOf":[{"type":"string"},{"type":"null"}]}
              },"required":["status"],"additionalProperties":false}}
            },"required":["results"],"${'$'}defs":{"note":{"properties":{"text":{"type":"string"}},"additionalProperties":false}},
            "additionalProperties":false}
            """,
        )
        assertEquals(expected, JsonSchemas.forAnthropic(input))
    }

    @Test
    fun `strict compatibility needs closed objects listing every property as required`() {
        assertTrue(
            JsonSchemas.isOpenAiStrictCompatible(
                schema("""{"type":"object","properties":{"a":{"type":"array","items":{"type":"object","properties":{"b":{"type":"string"}},"required":["b"],"additionalProperties":false}}},"required":["a"],"additionalProperties":false}"""),
            ),
        )
        assertFalse(
            JsonSchemas.isOpenAiStrictCompatible(schema("""{"type":"object","properties":{"a":{"type":"string"}},"required":["a"]}""")),
            "additionalProperties missing",
        )
        assertFalse(
            JsonSchemas.isOpenAiStrictCompatible(
                schema("""{"type":"object","properties":{"a":{"type":"string"},"b":{"type":"string"}},"required":["a"],"additionalProperties":false}"""),
            ),
            "b is optional",
        )
        assertFalse(
            JsonSchemas.isOpenAiStrictCompatible(
                schema("""{"type":"object","properties":{"a":{"type":"array","items":{"type":"object","properties":{"b":{"type":"string"}}}}},"required":["a"],"additionalProperties":false}"""),
            ),
            "nested object is open",
        )
        assertTrue(JsonSchemas.isOpenAiStrictCompatible(schema("""{"type":"string"}""")))
    }
}
