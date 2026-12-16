package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test

/** The card part of the generated OpenAPI document, and the board schemas that carry cards. */
class CardOpenApiSnapshotTest : OpenApiDocumentTest() {
    // tests.md: be-cards A88
    @Test
    fun `columns of a full board have a schema of their own with cards`() {
        val paths = document.map("paths")
        val boardColumn =
            schema(
                paths
                    .map("/api/v1/boards/{boardId}")
                    .map("get")
                    .responseSchema("200"),
            ).itemSchema("columns")
        val column =
            paths
                .map("/api/v1/boards/{boardId}/columns")
                .map("post")
                .responseSchema("201")
        val card =
            paths
                .map(CARD_PATH)
                .map("get")
                .responseSchema("200")

        assertSchema(
            boardColumn,
            required = setOf("id", "name", "position", "createdAt", "updatedAt", "cards"),
        )
        assertThat(schema(boardColumn).itemSchema("cards")).isEqualTo(card)
        assertThat(schema(column).map("properties").keys).doesNotContain("cards")
    }

    // tests.md: be-cards A89
    @Test
    fun `only the board list item has the required integer cardCount`() {
        val paths = document.map("paths")
        val list =
            paths
                .map("/api/v1/boards")
                .map("get")
                .responseSchema("200")
        val item = schema(schema(list).itemSchema("boards"))
        val board =
            schema(
                paths
                    .map("/api/v1/boards/{boardId}")
                    .map("get")
                    .responseSchema("200"),
            )

        assertThat((item["required"] as List<*>).contains("cardCount")).isEqualTo(true)
        assertThat(item.map("properties").map("cardCount")["type"]).isEqualTo("integer")
        assertThat(board.map("properties").keys).doesNotContain("cardCount")
    }

    private fun cardOperations(): Map<String, Map<String, Any?>> {
        val paths = document.map("paths")
        return mapOf(
            "createCard" to paths.map(CREATE_CARD_PATH).map("post"),
            "getCard" to paths.map(CARD_PATH).map("get"),
            "updateCard" to paths.map(CARD_PATH).map("patch"),
            "deleteCard" to paths.map(CARD_PATH).map("delete"),
            "moveCard" to paths.map(MOVE_CARD_PATH).map("post"),
        )
    }

    // tests.md: be-cards A75
    @Test
    fun `card operations have their paths, operationIds and the tag Cards`() {
        val paths = document.map("paths")

        assertThat(paths.map(CREATE_CARD_PATH).keys).isEqualTo(setOf("post"))
        assertThat(paths.map(CARD_PATH).keys).isEqualTo(setOf("get", "patch", "delete"))
        assertThat(paths.map(MOVE_CARD_PATH).keys).isEqualTo(setOf("post"))
        cardOperations().forEach { (operationId, operation) ->
            assertThat(operation["operationId"]).isEqualTo(operationId)
            assertThat(operation["tags"], operationId).isEqualTo(listOf("Cards"))
        }
    }

    // tests.md: be-cards A76
    @Test
    fun `card operations document their statuses and error codes`() {
        val operations = cardOperations()

        assertThat(
            operations.mapValues {
                it.value
                    .map("responses")
                    .keys
            },
        ).isEqualTo(
            mapOf(
                "createCard" to setOf("201", "400", "401", "404", "413", "415", "500"),
                "getCard" to setOf("200", "401", "404", "500"),
                "updateCard" to setOf("200", "400", "401", "404", "413", "415", "500"),
                "deleteCard" to setOf("204", "401", "404", "500"),
                "moveCard" to setOf("200", "400", "401", "404", "413", "415", "500"),
            ),
        )
        operations.forEach { (operationId, operation) ->
            assertThat(operation.errorCodes("404"), operationId).isEqualTo("Error codes: NOT_FOUND")
        }
        listOf("createCard", "updateCard", "moveCard").forEach {
            assertThat(operations.getValue(it).errorCodes("400"), it)
                .isEqualTo("Error codes: VALIDATION_FAILED, MALFORMED_REQUEST")
        }
    }

    // tests.md: be-cards A77
    @Test
    fun `card response schemas are required, non-null and formatted`() {
        val operations = cardOperations()
        val card = operations.getValue("getCard").responseSchema("200")
        val list = operations.getValue("moveCard").responseSchema("200")
        val label =
            document
                .map("paths")
                .map("/api/v1/labels")
                .map("post")
                .responseSchema("201")

        assertThat(operations.getValue("createCard").responseSchema("201")).isEqualTo(card)
        assertThat(operations.getValue("updateCard").responseSchema("200")).isEqualTo(card)
        assertSchema(
            card,
            required =
                setOf(
                    "id",
                    "columnId",
                    "number",
                    "title",
                    "description",
                    "labels",
                    "position",
                    "createdAt",
                    "updatedAt",
                ),
        )
        val properties = schema(card).map("properties")
        listOf("id", "columnId").forEach { assertThat(properties.map(it)["format"], it).isEqualTo("uuid") }
        listOf("number", "position").forEach {
            assertThat(properties.map(it), it).isEqualTo(mapOf("type" to "integer", "format" to "int32"))
        }
        assertThat(properties.map("labels")["type"]).isEqualTo("array")
        assertThat(schema(card).itemSchema("labels")).isEqualTo(label)
        assertSchema(list, required = setOf("cards"))
        assertThat(schema(list).itemSchema("cards")).isEqualTo(card)
    }

    // tests.md: be-cards A78
    @Test
    fun `card request schemas list their fields and nothing is nullable`() {
        val operations = cardOperations()
        val create = operations.getValue("createCard").requestSchema()
        val update = operations.getValue("updateCard").requestSchema()
        val move = operations.getValue("moveCard").requestSchema()

        assertSchema(create, required = setOf("title"))
        assertSchema(update, properties = setOf("title", "description", "labelIds"), required = emptySet())
        assertSchema(move, required = setOf("columnId", "position"))
        val labelIds = schema(update).map("properties").map("labelIds")
        assertThat(labelIds["type"]).isEqualTo("array")
        assertThat(labelIds.map("items")["type"]).isEqualTo("string")
        assertThat(labelIds.map("items")["format"]).isEqualTo("uuid")
        assertThat(labelIds.map("items")["nullable"]).isNull()
        assertThat(schema(move).map("properties").map("columnId")["format"]).isEqualTo("uuid")
        assertThat(schema(move).map("properties").map("position")["type"]).isEqualTo("integer")
    }

    private companion object {
        const val CREATE_CARD_PATH = "/api/v1/boards/{boardId}/columns/{columnId}/cards"
        const val CARD_PATH = "/api/v1/boards/{boardId}/cards/{cardId}"
        const val MOVE_CARD_PATH = "/api/v1/boards/{boardId}/cards/{cardId}/move"
    }
}
