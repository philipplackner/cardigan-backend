package com.plcoding.cardigan.board.api.validation

import com.plcoding.cardigan.common.domain.exception.FieldErrorCode
import com.plcoding.cardigan.common.domain.exception.InvalidExportFileException

/** The path of the whole file. */
internal const val ROOT_PATH = "$"

/** The rules of an export file that have no [FieldErrorCode]. The names appear in the log. */
internal enum class BoardFileRule {
    NOT_JSON,
    WRONG_TYPE,
    UNSUPPORTED_FORMAT,
    UNSUPPORTED_VERSION,
    TOO_MANY_COLUMNS,
    TOO_MANY_CARDS,
    TOO_MANY_LABELS,
    TOO_MANY_CARD_LABELS,
    DUPLICATE_LABEL,
    UNDECLARED_LABEL,
    DUPLICATE_NUMBER,
}

internal fun reject(
    path: String,
    rule: BoardFileRule,
): Nothing = throw InvalidExportFileException(path, rule.name)

internal fun reject(
    path: String,
    rule: FieldErrorCode,
): Nothing = throw InvalidExportFileException(path, rule.name)
