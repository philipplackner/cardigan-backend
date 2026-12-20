package com.plcoding.cardigan.board.api.dto

import com.plcoding.cardigan.board.domain.model.CARD_DESCRIPTION_MAX_LENGTH
import com.plcoding.cardigan.board.domain.model.CARD_TITLE_MAX_LENGTH
import com.plcoding.cardigan.common.api.validation.PatchRequest
import com.plcoding.cardigan.common.api.validation.Required
import com.plcoding.cardigan.common.api.validation.ValidText
import com.plcoding.cardigan.common.api.validation.ValidUuid
import java.math.BigInteger
import java.time.Instant
import java.util.UUID

/** A card. Its [labels] are sorted by name. */
data class CardDto(
    val id: UUID,
    val columnId: UUID,
    val number: Int,
    val title: String,
    val description: String,
    val labels: List<LabelDto>,
    val position: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class CardListDto(
    val cards: List<CardDto>,
)

/** A column of a full board: the column's own fields plus all its cards in position order. */
data class BoardColumnDto(
    val id: UUID,
    val name: String,
    val position: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
    val cards: List<CardDto>,
)

data class CreateCardRequest(
    @Required
    @ValidText(min = 1, max = CARD_TITLE_MAX_LENGTH)
    val title: String?,
)

/** [labelIds] replaces the card's whole label set. */
class UpdateCardRequest : PatchRequest() {
    @ValidText(min = 1, max = CARD_TITLE_MAX_LENGTH)
    var title: String? = null
        set(value) {
            field = sent("title", value)
        }

    @ValidText(max = CARD_DESCRIPTION_MAX_LENGTH, multiline = true)
    var description: String? = null
        set(value) {
            field = sent("description", value)
        }

    var labelIds: List<
        @Required @ValidUuid
        String?,
    >? = null
        set(value) {
            field = sent("labelIds", value)
        }
}

/**
 * [position] is the card's final index in the column [columnId]. Its range depends on that column,
 * so the service checks it.
 */
data class MoveCardRequest(
    @Required
    @ValidUuid
    val columnId: String?,
    @Required
    val position: BigInteger?,
)
