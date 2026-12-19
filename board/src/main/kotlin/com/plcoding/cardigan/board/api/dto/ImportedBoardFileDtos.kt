package com.plcoding.cardigan.board.api.dto

import com.plcoding.cardigan.board.api.validation.ImportedBoardKeyDeserializer
import com.plcoding.cardigan.board.api.validation.ImportedCardsDeserializer
import com.plcoding.cardigan.board.api.validation.ImportedColumnsDeserializer
import com.plcoding.cardigan.board.api.validation.ImportedLabelsDeserializer
import tools.jackson.databind.annotation.JsonDeserialize
import java.math.BigInteger

// The properties are `var`, because Jackson needs a setter when a field is sent again after all others.

/** An uploaded export file before its values are checked. It declares only the fields the import uses. */
internal data class ImportedBoardFileDto(
    var format: String?,
    var formatVersion: BigInteger?,
    var board: ImportedBoardDto?,
)

/** The lists stop one entry past their item limit. */
internal data class ImportedBoardDto(
    var name: String?,
    @param:JsonDeserialize(using = ImportedBoardKeyDeserializer::class)
    var key: ImportedBoardKeyDto?,
    @param:JsonDeserialize(using = ImportedLabelsDeserializer::class)
    var labels: List<ImportedLabelDto?>?,
    @param:JsonDeserialize(using = ImportedColumnsDeserializer::class)
    var columns: List<ImportedColumnDto?>?,
)

/** The key in the file, which may have any JSON type. [text] is null unless it is a string. */
internal data class ImportedBoardKeyDto(
    val text: String?,
)

internal data class ImportedLabelDto(
    var name: String?,
    var color: String?,
)

internal data class ImportedColumnDto(
    var name: String?,
    @param:JsonDeserialize(using = ImportedCardsDeserializer::class)
    var cards: List<ImportedCardDto?>?,
)

/** A missing [description] means the empty string, but `null` is not allowed. */
internal data class ImportedCardDto(
    var number: BigInteger?,
    var title: String?,
    var description: String? = "",
    var labels: List<String?>?,
)
