package com.plcoding.cardigan.board.domain.model

import java.time.Instant
import java.util.UUID

const val CARD_TITLE_MAX_LENGTH = 200
const val CARD_DESCRIPTION_MAX_LENGTH = 10_000

/**
 * A card of a board. [number] is unique in the board and never changes. The cards of one column have
 * the positions 0 to n-1, each used once. [labels] has no guaranteed order.
 */
data class Card(
    val id: UUID,
    val boardId: UUID,
    val columnId: UUID,
    val number: Int,
    val title: String,
    val description: String,
    val labels: List<Label>,
    val position: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    init {
        require(number >= 1) { "Card number must be at least 1" }
        require(position >= 0) { "Position must not be negative" }
        require(labels.distinctBy { it.id }.size == labels.size) { "A card carries each label at most once" }
    }
}

/** The fields an update sent. Null means the field was not sent and keeps its value. */
data class CardChanges(
    val title: String? = null,
    val description: String? = null,
    val labelIds: Set<UUID>? = null,
)
