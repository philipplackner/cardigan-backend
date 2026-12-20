package com.plcoding.cardigan.board.api.validation

import com.plcoding.cardigan.board.api.dto.ImportedBoardDto
import com.plcoding.cardigan.board.api.dto.ImportedBoardFileDto
import com.plcoding.cardigan.board.api.dto.ImportedBoardKeyDto
import com.plcoding.cardigan.board.api.dto.ImportedCardDto
import com.plcoding.cardigan.board.api.dto.ImportedColumnDto
import com.plcoding.cardigan.board.api.dto.ImportedLabelDto
import com.plcoding.cardigan.board.api.dto.LabelColorDto
import com.plcoding.cardigan.board.api.mapper.BOARD_FILE_FORMAT
import com.plcoding.cardigan.board.api.mapper.BOARD_FILE_FORMAT_VERSION
import com.plcoding.cardigan.board.api.mapper.toLabelColor
import com.plcoding.cardigan.board.domain.model.BOARD_NAME_MAX_LENGTH
import com.plcoding.cardigan.board.domain.model.BoardImport
import com.plcoding.cardigan.board.domain.model.CARD_DESCRIPTION_MAX_LENGTH
import com.plcoding.cardigan.board.domain.model.CARD_TITLE_MAX_LENGTH
import com.plcoding.cardigan.board.domain.model.COLUMN_NAME_MAX_LENGTH
import com.plcoding.cardigan.board.domain.model.ImportedCard
import com.plcoding.cardigan.board.domain.model.ImportedColumn
import com.plcoding.cardigan.board.domain.model.ImportedLabel
import com.plcoding.cardigan.board.domain.model.LABEL_NAME_MAX_LENGTH
import com.plcoding.cardigan.board.domain.model.LabelColor
import com.plcoding.cardigan.board.domain.model.checkBoardKey
import com.plcoding.cardigan.board.domain.model.normalizeBoardKey
import com.plcoding.cardigan.board.domain.text.foldCase
import com.plcoding.cardigan.board.domain.text.sortCombiningMarks
import com.plcoding.cardigan.common.domain.exception.FieldErrorCode
import com.plcoding.cardigan.common.domain.text.checkText
import com.plcoding.cardigan.common.domain.text.normalizeText
import java.math.BigInteger

private const val IMPORT_MAX_CARD_LABELS = 10_000
private val cardNumbers = BigInteger.ONE..BigInteger.valueOf(1_000_000_000)

/**
 * Normalizes and checks the values of one export file in document order and stops at the first
 * violation. [key] is the normalized key part, or null to use the file's key.
 */
internal class BoardFileChecker(
    private val key: String?,
) {
    private val labelKeys = mutableSetOf<String>()
    private val usedNumbers = mutableSetOf<BigInteger>()
    private var cardLabelCount = 0

    fun check(file: ImportedBoardFileDto?): BoardImport {
        val root = required(file, ROOT_PATH)
        if (required(root.format, "format") != BOARD_FILE_FORMAT) reject("format", BoardFileRule.UNSUPPORTED_FORMAT)
        if (required(root.formatVersion, "formatVersion") != BOARD_FILE_FORMAT_VERSION.toBigInteger()) {
            reject("formatVersion", BoardFileRule.UNSUPPORTED_VERSION)
        }
        val board = required(root.board, "board")
        checkItemLimits(board)
        return BoardImport(
            name = line(board.name, "board.name", BOARD_NAME_MAX_LENGTH),
            key = key ?: fileKey(board.key),
            labels = entries(board.labels, "board.labels", ::label),
            columns = entries(board.columns, "board.columns", ::column),
        )
    }

    private fun checkItemLimits(board: ImportedBoardDto) {
        val columns = board.columns.orEmpty()
        val labels = board.labels.orEmpty()
        when {
            columns.size > IMPORT_MAX_COLUMNS -> {
                reject("board.columns", BoardFileRule.TOO_MANY_COLUMNS)
            }

            columns.sumOf { it?.cards?.size ?: 0 } > IMPORT_MAX_CARDS -> {
                reject("board.columns", BoardFileRule.TOO_MANY_CARDS)
            }

            labels.size > IMPORT_MAX_LABELS -> {
                reject("board.labels", BoardFileRule.TOO_MANY_LABELS)
            }
        }
    }

    private fun fileKey(raw: ImportedBoardKeyDto?): String {
        val text = required(raw, "board.key").text ?: reject("board.key", BoardFileRule.WRONG_TYPE)
        val normalized = normalizeBoardKey(text)
        checkBoardKey(normalized)?.let { reject("board.key", it) }
        return normalized
    }

    private fun label(
        raw: ImportedLabelDto,
        path: String,
    ): ImportedLabel {
        val name = line(raw.name, "$path.name", LABEL_NAME_MAX_LENGTH)
        if (!labelKeys.add(foldCase(name))) reject("$path.name", BoardFileRule.DUPLICATE_LABEL)
        return ImportedLabel(name, color(raw.color, "$path.color"))
    }

    private fun color(
        raw: String?,
        path: String,
    ): LabelColor {
        val name = required(raw, path)
        val color = LabelColorDto.entries.find { it.name == name } ?: reject(path, FieldErrorCode.INVALID_VALUE)
        return color.toLabelColor()
    }

    private fun column(
        raw: ImportedColumnDto,
        path: String,
    ): ImportedColumn =
        ImportedColumn(
            name = line(raw.name, "$path.name", COLUMN_NAME_MAX_LENGTH),
            cards = entries(raw.cards, "$path.cards", ::card),
        )

    private fun card(
        raw: ImportedCardDto,
        path: String,
    ): ImportedCard =
        ImportedCard(
            number = number(raw.number, "$path.number"),
            title = line(raw.title, "$path.title", CARD_TITLE_MAX_LENGTH),
            description = description(raw.description, "$path.description"),
            labelKeys = cardLabels(raw.labels, "$path.labels"),
        )

    private fun number(
        raw: BigInteger?,
        path: String,
    ): Int {
        val number = required(raw, path)
        if (number !in cardNumbers) reject(path, FieldErrorCode.OUT_OF_RANGE)
        if (!usedNumbers.add(number)) reject(path, BoardFileRule.DUPLICATE_NUMBER)
        return number.toInt()
    }

    private fun cardLabels(
        raw: List<String?>?,
        path: String,
    ): Set<String> {
        val keys =
            entries(raw, path) { name, entryPath ->
                val nameKey = foldCase(normalize(name))
                if (nameKey !in labelKeys) reject(entryPath, BoardFileRule.UNDECLARED_LABEL)
                nameKey
            }.toSet()
        cardLabelCount += keys.size
        if (cardLabelCount > IMPORT_MAX_CARD_LABELS) reject("board.columns", BoardFileRule.TOO_MANY_CARD_LABELS)
        return keys
    }

    private fun description(
        raw: String?,
        path: String,
    ): String = text(raw, path, min = 0, max = CARD_DESCRIPTION_MAX_LENGTH, multiline = true)

    private fun line(
        raw: String?,
        path: String,
        max: Int,
    ): String = text(raw, path, min = 1, max = max, multiline = false)

    private fun text(
        raw: String?,
        path: String,
        min: Int,
        max: Int,
        multiline: Boolean,
    ): String {
        val text = normalize(required(raw, path))
        checkText(text, min, max, multiline)?.let { reject(path, it) }
        return text
    }

    private fun normalize(raw: String): String = normalizeText(sortCombiningMarks(raw))

    private fun <T : Any, R> entries(
        raw: List<T?>?,
        path: String,
        check: (T, String) -> R,
    ): List<R> =
        required(raw, path).mapIndexed { index, entry ->
            val entryPath = "$path[$index]"
            check(required(entry, entryPath), entryPath)
        }

    private fun <T : Any> required(
        value: T?,
        path: String,
    ): T = value ?: reject(path, FieldErrorCode.REQUIRED)
}
