package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test

/** The export and import part of the generated OpenAPI document. */
class BoardFileOpenApiSnapshotTest : OpenApiDocumentTest() {
    private fun exportOperation() =
        document
            .map("paths")
            .map("/api/v1/boards/{boardId}/export")
            .map("get")

    private fun importOperation() =
        document
            .map("paths")
            .map("/api/v1/boards/import")
            .map("post")

    private fun Map<String, Any?>.documents(
        status: String,
        vararg codes: String,
    ) {
        codes.forEach { assertThat(errorCodes(status) as String, "codes of $status").contains(it) }
    }

    // tests.md: be-import-export A51
    @Test
    fun `exportBoard is documented as a binary download`() {
        val operation = exportOperation()

        assertThat(operation["operationId"]).isEqualTo("exportBoard")
        assertThat(operation["tags"]).isEqualTo(listOf("Boards"))
        assertThat(operation.map("responses").keys).isEqualTo(setOf("200", "401", "404", "500"))
        operation.documents("404", "NOT_FOUND")
        assertThat(
            operation
                .map("responses")
                .map("200")
                .map("content"),
        ).isEqualTo(
            mapOf("application/json" to mapOf("schema" to mapOf("type" to "string", "format" to "binary"))),
        )
    }

    // tests.md: be-import-export A51
    @Test
    fun `no schema of the file's content is documented`() {
        val schemas = document.map("components").map("schemas")

        assertThat(schemas.keys.filter { it.startsWith("BoardFile") }).isEmpty()
        val withFileFields =
            schemas.filterValues { schema ->
                val properties =
                    schema
                        .asStringMap()["properties"]
                        ?.asStringMap()
                        .orEmpty()
                "formatVersion" in properties || "exportedAt" in properties
            }
        assertThat(withFileFields.keys).isEmpty()
    }

    // tests.md: be-import-export A52
    @Test
    fun `importBoard documents its statuses and codes and returns a full board`() {
        val operation = importOperation()

        assertThat(operation["operationId"]).isEqualTo("importBoard")
        assertThat(operation["tags"]).isEqualTo(listOf("Boards"))
        assertThat(operation.map("responses").keys)
            .isEqualTo(setOf("201", "400", "401", "409", "413", "415", "422", "500"))
        operation.documents("400", "VALIDATION_FAILED", "MALFORMED_REQUEST")
        operation.documents("409", "CONFLICT")
        operation.documents("422", "INVALID_EXPORT_FILE")
        val getBoard =
            document
                .map("paths")
                .map("/api/v1/boards/{boardId}")
                .map("get")
        assertThat(operation.responseSchema("201")).isEqualTo(getBoard.responseSchema("200"))
    }

    // tests.md: be-import-export A53
    @Test
    fun `the import request is form data with a required file and an optional key`() {
        val operation = importOperation()
        val content = operation.map("requestBody").map("content")

        assertThat(content.keys).isEqualTo(setOf("multipart/form-data"))
        val documented = content.map("multipart/form-data").map("schema")
        val schema = (documented["\$ref"] as String?)?.let { schema(it.substringAfterLast('/')) } ?: documented
        val properties = schema.map("properties")
        assertThat(properties.keys).isEqualTo(setOf("file", "key"))
        assertThat(properties.map("file")["type"]).isEqualTo("string")
        assertThat(properties.map("file")["format"]).isEqualTo("binary")
        assertThat(properties.map("key")["type"]).isEqualTo("string")
        listOf("file", "key").forEach { assertThat(properties.map(it)["nullable"], "$it nullable").isNull() }
        assertThat(schema["required"]).isEqualTo(listOf("file"))
        val queryParameters =
            (operation["parameters"] as List<*>?).orEmpty().filter { it.asStringMap()["in"] == "query" }
        assertThat(queryParameters).isEmpty()
    }
}
