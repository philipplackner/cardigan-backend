package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.plcoding.cardigan.common.PostgresTestConfig
import org.junit.jupiter.api.Tag
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.client.RestTestClient
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.json.JsonMapper

/** Reads the generated OpenAPI document and its operations and schemas. */
@Tag("integration")
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["springdoc.api-docs.enabled=true"],
)
@ActiveProfiles("test")
@Import(PostgresTestConfig::class)
abstract class OpenApiDocumentTest {
    @LocalServerPort
    private lateinit var port: String

    protected val generated: String by lazy {
        val raw =
            RestTestClient
                .bindToServer()
                .baseUrl("http://localhost:$port")
                .build()
                .get()
                .uri("/v3/api-docs")
                .exchange()
                .expectStatus()
                .isOk
                .returnResult(String::class.java)
                .responseBody!!
        val tree = jsonMapper.readValue(raw, Any::class.java)
        prettyMapper.writeValueAsString(tree).replace("\r\n", "\n") + "\n"
    }

    protected val document: Map<String, Any?> by lazy { generated.asMap() }

    protected fun schema(name: String): Map<String, Any?> =
        document
            .map("components")
            .map("schemas")
            .map(name)

    protected fun assertSchema(
        name: String,
        required: Set<String>,
        properties: Set<String> = required,
    ) {
        val schema = schema(name)
        assertThat(schema.map("properties").keys, "$name properties").isEqualTo(properties)
        assertThat((schema["required"] as List<*>?).orEmpty().toSet(), "$name required").isEqualTo(required)
        schema.map("properties").forEach { (property, definition) ->
            assertThat(definition.asStringMap()["nullable"], "$name.$property nullable").isNull()
        }
    }

    /** The name of the schema that the items of the array [property] refer to. */
    protected fun Map<String, Any?>.itemSchema(property: String): String =
        (
            map("properties")
                .map(property)
                .map("items")["\$ref"] as String
        ).substringAfterLast('/')

    protected fun Map<String, Any?>.errorCodes(status: String): Any? = map("responses").map(status)["description"]

    protected fun Map<String, Any?>.responseSchema(status: String): String =
        (
            map("responses")
                .map(status)
                .map("content")
                .map("application/json")
                .map("schema")["\$ref"] as String
        ).substringAfterLast('/')

    protected fun Map<String, Any?>.requestSchema(): String =
        (
            map("requestBody")
                .map("content")
                .map("application/json")
                .map("schema")["\$ref"] as String
        ).substringAfterLast('/')

    private fun String.asMap(): Map<String, Any?> = jsonMapper.readValue(this, Map::class.java).asStringMap()

    protected fun Map<String, Any?>.map(key: String): Map<String, Any?> = this[key].asStringMap()

    @Suppress("UNCHECKED_CAST")
    protected fun Any?.asStringMap(): Map<String, Any?> = this as Map<String, Any?>

    private companion object {
        val jsonMapper: JsonMapper = JsonMapper.builder().build()
        val prettyMapper: JsonMapper =
            JsonMapper
                .builder()
                .enable(SerializationFeature.INDENT_OUTPUT)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .build()
    }
}
