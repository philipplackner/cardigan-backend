package com.plcoding.cardigan.board.api.mapper

import assertk.all
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import assertk.assertions.prop
import com.plcoding.cardigan.board.api.dto.BoardDto
import com.plcoding.cardigan.board.api.dto.BoardListDto
import com.plcoding.cardigan.board.api.dto.BoardSummaryDto
import com.plcoding.cardigan.board.api.dto.ColumnDto
import com.plcoding.cardigan.board.api.dto.ColumnListDto
import com.plcoding.cardigan.board.api.dto.CreateBoardRequest
import com.plcoding.cardigan.board.api.dto.CreateColumnRequest
import com.plcoding.cardigan.board.api.dto.MoveColumnRequest
import com.plcoding.cardigan.board.api.dto.UpdateBoardRequest
import com.plcoding.cardigan.board.api.dto.UpdateColumnRequest
import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.BoardSummary
import com.plcoding.cardigan.board.domain.model.BoardWithColumns
import com.plcoding.cardigan.board.domain.model.Column
import org.junit.jupiter.api.Test
import java.math.BigInteger
import java.time.Instant
import java.util.UUID

class BoardDtoMappersTest {
    private val created = Instant.parse("2026-11-15T09:15:30.123Z")
    private val updated = Instant.parse("2026-11-15T09:16:30.123Z")
    private val board = Board(UUID.randomUUID(), UUID.randomUUID(), "Roadmap", "CRD", created, updated)

    private fun column(
        name: String,
        position: Int,
    ) = Column(UUID.randomUUID(), board.id, name, position, created, updated)

    @Test
    fun `create board request gives a normalized name`() {
        assertThat(CreateBoardRequest("  Roadma\u0308p \u3000", "CRD").toBoardName()).isEqualTo("Roadm\u00e4p")
    }

    @Test
    fun `create board request gives a normalized uppercase key`() {
        assertThat(CreateBoardRequest("Roadmap", " crd ").toBoardKey()).isEqualTo("CRD")
    }

    @Test
    fun `update board request gives a normalized name, or null when not sent`() {
        assertThat(UpdateBoardRequest().apply { name = " Platform " }.toBoardName()).isEqualTo("Platform")
        assertThat(UpdateBoardRequest().toBoardName()).isNull()
    }

    @Test
    fun `column requests give a normalized name, or null when not sent`() {
        assertThat(CreateColumnRequest(" Review\t").toColumnName()).isEqualTo("Review")
        assertThat(UpdateColumnRequest().apply { name = " QA " }.toColumnName()).isEqualTo("QA")
        assertThat(UpdateColumnRequest().toColumnName()).isNull()
    }

    @Test
    fun `required fields of an unvalidated request fail fast with IllegalStateException`() {
        assertFailure { CreateBoardRequest(null, "CRD").toBoardName() }.isInstanceOf<IllegalStateException>()
        assertFailure { CreateBoardRequest("Roadmap", null).toBoardKey() }.isInstanceOf<IllegalStateException>()
        assertFailure { CreateColumnRequest(null).toColumnName() }.isInstanceOf<IllegalStateException>()
        assertFailure { MoveColumnRequest(null).toPosition() }.isInstanceOf<IllegalStateException>()
    }

    @Test
    fun `move request keeps a position beyond Long`() {
        val huge = BigInteger("99999999999999999999")

        assertThat(MoveColumnRequest(huge).toPosition()).isEqualTo(huge)
    }

    @Test
    fun `full board has its own fields and the columns in position order`() {
        val done = column("Done", 2)
        val todo = column("To do", 0)
        val doing = column("In progress", 1)

        val dto = BoardWithColumns(board, listOf(done, todo, doing), cards = emptyList()).toBoardDto()

        assertThat(dto).all {
            prop(BoardDto::id).isEqualTo(board.id)
            prop(BoardDto::name).isEqualTo("Roadmap")
            prop(BoardDto::key).isEqualTo("CRD")
            prop(BoardDto::createdAt).isEqualTo(created)
            prop(BoardDto::updatedAt).isEqualTo(updated)
        }
        assertThat(dto.columns.map { ColumnDto(it.id, it.name, it.position, it.createdAt, it.updatedAt) })
            .isEqualTo(listOf(todo, doing, done).map { it.toColumnDto() })
    }

    @Test
    fun `list item has the board's fields`() {
        assertThat(BoardSummary(board, cardCount = 2).toBoardSummaryDto()).all {
            prop(BoardSummaryDto::id).isEqualTo(board.id)
            prop(BoardSummaryDto::name).isEqualTo("Roadmap")
            prop(BoardSummaryDto::key).isEqualTo("CRD")
            prop(BoardSummaryDto::cardCount).isEqualTo(2)
            prop(BoardSummaryDto::createdAt).isEqualTo(created)
            prop(BoardSummaryDto::updatedAt).isEqualTo(updated)
        }
    }

    @Test
    fun `board list keeps the given order`() {
        val first = BoardSummary(board.copy(id = UUID.randomUUID(), key = "ZZ"), cardCount = 1)
        val second = BoardSummary(board, cardCount = 2)

        assertThat(listOf(first, second).toBoardListDto())
            .isEqualTo(BoardListDto(listOf(first.toBoardSummaryDto(), second.toBoardSummaryDto())))
    }

    @Test
    fun `column has no board ID`() {
        val column = column("Review", 3)

        assertThat(column.toColumnDto()).isEqualTo(ColumnDto(column.id, "Review", 3, created, updated))
        assertThat(
            ColumnDto::class.java.declaredFields
                .filterNot { it.isSynthetic }
                .map { it.name }
                .toSet(),
        ).isEqualTo(setOf("id", "name", "position", "createdAt", "updatedAt"))
    }

    @Test
    fun `column list is in position order`() {
        val b = column("B", 1)
        val a = column("A", 0)

        assertThat(listOf(b, a).toColumnListDto()).isEqualTo(ColumnListDto(listOf(a.toColumnDto(), b.toColumnDto())))
        assertThat(
            listOf(b, a)
                .toColumnListDto()
                .columns
                .map { it.name },
        ).containsExactly("A", "B")
    }
}
