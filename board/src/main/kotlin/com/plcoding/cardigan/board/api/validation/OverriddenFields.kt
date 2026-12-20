package com.plcoding.cardigan.board.api.validation

import com.plcoding.cardigan.board.api.dto.ImportedBoardDto
import com.plcoding.cardigan.board.api.dto.ImportedBoardFileDto
import com.plcoding.cardigan.board.api.dto.ImportedCardDto
import com.plcoding.cardigan.board.api.dto.ImportedColumnDto
import com.plcoding.cardigan.board.api.dto.ImportedLabelDto
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.util.JsonParserDelegate
import java.util.BitSet

// Only these are tracked, so a file full of unknown fields takes no memory.
private val declaredFields: Set<String> =
    listOf(
        ImportedBoardFileDto::class,
        ImportedBoardDto::class,
        ImportedLabelDto::class,
        ImportedColumnDto::class,
        ImportedCardDto::class,
    ).flatMap { dto ->
        dto.java.declaredFields
            .map { it.name }
    }.toSet()

/**
 * Reads the JSON value at the current token to its end and returns which of its fields are sent again
 * later in the same object. A field is identified by its index among all field names of the value.
 */
internal fun JsonParser.findOverriddenFields(): BitSet {
    val overridden = BitSet()
    val openObjects = mutableListOf<MutableMap<String, Int>>()
    var fieldIndex = 0
    var depth = 0
    do {
        when (currentToken()) {
            JsonToken.START_OBJECT -> {
                depth++
                openObjects += HashMap(0)
            }

            JsonToken.START_ARRAY -> {
                depth++
            }

            JsonToken.END_OBJECT -> {
                depth--
                openObjects.removeLast()
            }

            JsonToken.END_ARRAY -> {
                depth--
            }

            JsonToken.PROPERTY_NAME -> {
                val name = currentName()
                if (name in declaredFields) {
                    openObjects
                        .last()
                        .put(name, fieldIndex)
                        ?.let(overridden::set)
                }
                fieldIndex++
            }

            else -> {
                Unit
            }
        }
    } while (depth > 0 && nextToken() != null)
    return overridden
}

/**
 * Leaves out the [overridden] fields with their values, so nothing in them is bound or checked. Only
 * [nextToken] and [skipChildren] count the field names. Binding the import DTOs uses no other method
 * that moves on, such as `nextName`.
 */
internal class LastFieldsParser(
    delegate: JsonParser,
    private val overridden: BitSet,
) : JsonParserDelegate(delegate) {
    private var fieldIndex = 0

    override fun nextToken(): JsonToken? {
        var token = nextCounted()
        while (token == JsonToken.PROPERTY_NAME && overridden.get(fieldIndex - 1)) {
            skipValue()
            token = nextCounted()
        }
        return token
    }

    private fun nextCounted(): JsonToken? {
        val token = delegate.nextToken()
        if (token == JsonToken.PROPERTY_NAME) fieldIndex++
        return token
    }

    private fun skipValue() {
        var depth = 0
        do {
            val token = nextCounted()
            if (token?.isStructStart == true) depth++
            if (token?.isStructEnd == true) depth--
        } while (depth > 0 && token != null)
    }

    override fun skipChildren(): JsonParser {
        var depth = if (currentToken()?.isStructStart == true) 1 else 0
        while (depth > 0) {
            val token = nextToken() ?: break
            if (token.isStructStart) depth++
            if (token.isStructEnd) depth--
        }
        return this
    }
}
