package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import com.plcoding.cardigan.board.domain.exception.LabelNotFoundException
import com.plcoding.cardigan.board.domain.model.CardChanges
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.hibernate.resource.jdbc.spi.StatementInspector
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Runs [beforeLabelRead] once, right before the next query that reads the labels of cards. */
class LabelReadHook : StatementInspector {
    override fun inspect(sql: String): String {
        if (sql.startsWith("select", ignoreCase = true) && "card_labels" in sql) {
            beforeLabelRead.getAndSet(null)?.invoke()
        }
        return sql
    }

    companion object {
        val beforeLabelRead = AtomicReference<(() -> Unit)?>()
    }
}

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = [
        "cardigan.board.lock-timeout=5s",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=" +
            "com.plcoding.cardigan.board.service.LabelReadHook",
    ],
)
class CardReadSnapshotIntegrationTest : BoardIntegrationTest() {
    @AfterEach
    fun removeHook() {
        LabelReadHook.beforeLabelRead.set(null)
    }

    // adversary: be-cards design > Card operations ("Get")
    @Test
    fun `card changed while it is read comes back as it was before the change`() {
        val board = boardService.create(owner, "Roadmap", "CRD")
        val boardId = board.board.id
        val bug = labelService.create(owner, "Bug", LabelColor.RED)
        val api = labelService.create(owner, "api", LabelColor.BLUE)
        val card = cardService.create(owner, boardId, board.columns[0].id, "Old")
        val before = cardService.update(owner, boardId, card.id, CardChanges(labelIds = setOf(bug.id)))
        val change = CardChanges(title = "New", labelIds = setOf(api.id))
        var changed = false
        LabelReadHook.beforeLabelRead.set {
            executor.submit { cardService.update(owner, boardId, card.id, change) }.get(10, TimeUnit.SECONDS)
            changed = true
        }

        val during = cardService.get(owner, boardId, card.id)

        assertThat(changed).isTrue()
        assertThat(during).isEqualTo(before)
        val after = cardService.get(owner, boardId, card.id)
        assertThat(after.title).isEqualTo("New")
        assertThat(after.labels).containsExactly(api)
    }

    // adversary: be-cards `labels` > Waits for a label are bounded; design > Board and label operations
    @Test
    fun `second delete of a label waits for the first and then finds no label`() {
        val board = boardService.create(owner, "Roadmap", "CRD")
        val boardId = board.board.id
        val bug = labelService.create(owner, "Bug", LabelColor.RED)
        val card = cardService.create(owner, boardId, board.columns[0].id, "A")
        cardService.update(owner, boardId, card.id, CardChanges(labelIds = setOf(bug.id)))

        val (first, second) =
            lineUp(
                boardId,
                { labelService.delete(owner, bug.id) },
                { labelService.delete(owner, bug.id) },
            )

        assertThat(first).isInstanceOf<Outcome.Success<*>>()
        assertThat(second).failure().isInstanceOf<LabelNotFoundException>()
        assertThat(storedCard(card)).isEqualTo(card)
    }
}
