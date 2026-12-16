package com.plcoding.cardigan

import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class CardRequestPrecedenceE2eTest : CardApiE2eTest() {
    // adversary: be-cards `error-responses` > Malformed path ID and unparseable body
    @ParameterizedTest
    @EnumSource(names = ["CREATE", "UPDATE", "MOVE"])
    fun `unparseable body wins over a malformed path ID`(endpoint: CardEndpoint) {
        val board = createBoard(token)

        val result =
            when (endpoint) {
                CardEndpoint.CREATE -> postCard(board.id, "abc", "{")
                CardEndpoint.UPDATE -> patchCard(board.id, "abc", "{")
                else -> postMove(board.id, "abc", "{")
            }

        result.assertProblem(ErrorCode.MALFORMED_REQUEST)
    }
}
