package com.plcoding.cardigan.board.infra.database.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.ForeignKey
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.Check
import org.hibernate.annotations.OnDelete
import org.hibernate.annotations.OnDeleteAction
import java.time.Instant
import java.util.UUID

@Entity
@Table(
    name = "cards",
    schema = "board_service",
    uniqueConstraints = [
        // Starts with board_id, so its index also serves loading a board's cards.
        UniqueConstraint(name = "cards_board_number_unique", columnNames = ["board_id", "number"]),
    ],
    indexes = [Index(name = "cards_column_position_idx", columnList = "column_id, position")],
)
@Check(name = "cards_number_positive", constraints = "number >= 1")
@Check(name = "cards_position_not_negative", constraints = "position >= 0")
class CardEntity(
    @Id
    var id: UUID,
    // Both references only carry their foreign key with ON DELETE CASCADE and are never navigated.
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
        name = "board_id",
        nullable = false,
        updatable = false,
        foreignKey = ForeignKey(name = "cards_board_id_fk"),
    )
    @OnDelete(action = OnDeleteAction.CASCADE)
    var board: BoardEntity,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
        name = "column_id",
        nullable = false,
        foreignKey = ForeignKey(name = "cards_column_id_fk"),
    )
    @OnDelete(action = OnDeleteAction.CASCADE)
    var column: ColumnEntity,
    @Column(nullable = false, updatable = false)
    var number: Int,
    @Column(nullable = false, length = 200)
    var title: String,
    @Column(nullable = false, length = 10_000)
    var description: String,
    @Column(nullable = false)
    var position: Int,
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant,
    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant,
)
