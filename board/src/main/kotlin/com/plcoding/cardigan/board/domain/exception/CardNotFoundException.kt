package com.plcoding.cardigan.board.domain.exception

import com.plcoding.cardigan.common.domain.exception.ResourceNotFoundException
import java.util.UUID

/** The board has no card with this ID. A card of another board counts as missing. */
class CardNotFoundException(
    cardId: UUID,
) : ResourceNotFoundException("No card $cardId")
