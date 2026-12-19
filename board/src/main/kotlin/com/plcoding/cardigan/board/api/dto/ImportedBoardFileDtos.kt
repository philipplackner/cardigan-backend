package com.plcoding.cardigan.board.api.dto

import com.plcoding.cardigan.board.api.validation.ImportedBoardKeyDeserializer
import com.plcoding.cardigan.board.api.validation.ImportedCardsDeserializer
import com.plcoding.cardigan.board.api.validation.ImportedColumnsDeserializer
import com.plcoding.cardigan.board.api.validation.ImportedLabelsDeserializer
import tools.jackson.databind.annotation.JsonDeserialize
import java.math.BigInteger

/** An uploaded export file before its values are checked. It declares only the fields the import uses. */
internal data class ImportedBoardFileDto(
    val format: String?,
    val formatVersion: BigInteger?,
    val board: ImportedBoardDto?,
)

/** The lists stop one entry past their item limit. */
internal data class ImportedBoardDto(
    val name: String?,
    @param:JsonDeserialize(using = ImportedBoardKeyDeserializer::class)
    val key: ImportedBoardKeyDto?,
    @param:JsonDeserialize(using = ImportedLabelsDeserializer::class)
    val labels: List<ImportedLabelDto?>?,
    @param:JsonDeserialize(using = ImportedColumnsDeserializer::class)
    val columns: List<ImportedColumnDto?>?,
)

/** The key in the file, which may have any JSON type. [text] is null unless it is a string. */
internal data class ImportedBoardKeyDto(
    val text: String?,
)

internal data class ImportedLabelDto(
    val name: String?,
    val color: String?,
)

internal data class ImportedColumnDto(
    val name: String?,
    @param:JsonDeserialize(using = ImportedCardsDeserializer::class)
    val cards: List<ImportedCardDto?>?,
)

/** A missing [description] means the empty string, but `null` is not allowed. */
internal data class ImportedCardDto(
    val number: BigInteger?,
    val title: String?,
    val description: String? = "",
    val labels: List<String?>?,
)
