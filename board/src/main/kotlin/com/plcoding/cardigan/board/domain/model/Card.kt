package com.plcoding.cardigan.board.domain.model

import java.time.Instant
import java.util.UUID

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
)

/** The fields an update sent. Null means the field was not sent and keeps its value. */
data class CardChanges(
    val title: String? = null,
    val description: String? = null,
    val labelIds: Set<UUID>? = null,
)
