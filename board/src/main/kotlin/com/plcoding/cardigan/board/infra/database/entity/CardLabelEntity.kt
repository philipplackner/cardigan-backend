package com.plcoding.cardigan.board.infra.database.entity

import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.ForeignKey
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.Index
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import org.hibernate.annotations.OnDelete
import org.hibernate.annotations.OnDeleteAction
import java.io.Serializable
import java.util.UUID

/** One label on one card. */
@Entity
@Table(
    name = "card_labels",
    schema = "board_service",
    indexes = [Index(name = "card_labels_label_idx", columnList = "label_id")],
)
@IdClass(CardLabelId::class)
class CardLabelEntity(
    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
        name = "card_id",
        nullable = false,
        updatable = false,
        foreignKey = ForeignKey(name = "card_labels_card_id_fk"),
    )
    @OnDelete(action = OnDeleteAction.CASCADE)
    var card: CardEntity,
    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
        name = "label_id",
        nullable = false,
        updatable = false,
        foreignKey = ForeignKey(name = "card_labels_label_id_fk"),
    )
    @OnDelete(action = OnDeleteAction.CASCADE)
    var label: LabelEntity,
)

/** The primary key of [CardLabelEntity]. Its properties are named like the entity's, as JPA requires. */
data class CardLabelId(
    var card: UUID? = null,
    var label: UUID? = null,
) : Serializable {
    private companion object {
        const val serialVersionUID = 1L
    }
}
