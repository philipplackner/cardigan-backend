package com.plcoding.cardigan.board.api.validation

import com.plcoding.cardigan.board.api.dto.ImportedBoardKeyDto
import com.plcoding.cardigan.board.api.dto.ImportedCardDto
import com.plcoding.cardigan.board.api.dto.ImportedColumnDto
import com.plcoding.cardigan.board.api.dto.ImportedLabelDto
import tools.jackson.core.JacksonException
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.ValueDeserializer

internal const val IMPORT_MAX_COLUMNS = 200
internal const val IMPORT_MAX_CARDS = 20_000
internal const val IMPORT_MAX_LABELS = 500

private const val CARDS_LEFT = "cardigan.import.cards-left"

internal class ImportedBoardKeyDeserializer : ValueDeserializer<ImportedBoardKeyDto>() {
    override fun deserialize(
        p: JsonParser,
        ctxt: DeserializationContext,
    ): ImportedBoardKeyDto {
        if (p.currentToken() == JsonToken.VALUE_STRING) return ImportedBoardKeyDto(p.string)
        p.skipChildren()
        return ImportedBoardKeyDto(text = null)
    }
}

internal class ImportedLabelsDeserializer : ValueDeserializer<List<ImportedLabelDto?>>() {
    override fun deserialize(
        p: JsonParser,
        ctxt: DeserializationContext,
    ): List<ImportedLabelDto?> =
        p.readFirstEntries(ctxt, limit = IMPORT_MAX_LABELS + 1) { ctxt.readValue(p, ImportedLabelDto::class.java) }
}

internal class ImportedColumnsDeserializer : ValueDeserializer<List<ImportedColumnDto?>>() {
    // Counted per finished column, so a `cards` field that is sent again doesn't use up the limit twice.
    override fun deserialize(
        p: JsonParser,
        ctxt: DeserializationContext,
    ): List<ImportedColumnDto?> {
        var cardsLeft = IMPORT_MAX_CARDS + 1
        return p.readFirstEntries(ctxt, limit = IMPORT_MAX_COLUMNS + 1) {
            ctxt.setAttribute(CARDS_LEFT, cardsLeft)
            val column = ctxt.readValue(p, ImportedColumnDto::class.java)
            cardsLeft -= column.cards?.size ?: 0
            column
        }
    }
}

internal class ImportedCardsDeserializer : ValueDeserializer<List<ImportedCardDto?>>() {
    override fun deserialize(
        p: JsonParser,
        ctxt: DeserializationContext,
    ): List<ImportedCardDto?> =
        p.readFirstEntries(ctxt, limit = ctxt.getAttribute(CARDS_LEFT) as Int) {
            ctxt.readValue(p, ImportedCardDto::class.java)
        }
}

private fun <T> JsonParser.readFirstEntries(
    ctxt: DeserializationContext,
    limit: Int,
    readEntry: () -> T,
): List<T?> {
    if (currentToken() != JsonToken.START_ARRAY) ctxt.handleUnexpectedToken(List::class.java, this)
    val entries = mutableListOf<T?>()
    while (nextToken() != JsonToken.END_ARRAY) {
        when {
            entries.size >= limit -> skipChildren()
            currentToken() == JsonToken.VALUE_NULL -> entries += null
            else -> entries += withIndex(entries.size, readEntry)
        }
    }
    return entries
}

private fun <T> withIndex(
    index: Int,
    readEntry: () -> T,
): T =
    try {
        readEntry()
    } catch (e: JacksonException) {
        throw e.prependPath(JacksonException.Reference(null, index))
    }
