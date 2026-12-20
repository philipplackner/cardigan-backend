package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.isLessThan
import com.plcoding.cardigan.board.domain.model.ImportedColumn
import jakarta.persistence.EntityManagerFactory
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = [
        "cardigan.board.lock-timeout=5s",
        "spring.jpa.properties.hibernate.jdbc.batch_size=100",
    ],
)
class BoardImportStatementsIntegrationTest : BoardIntegrationTest() {
    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    // tests.md: be-import-export C46
    @Test
    fun `import of 1,000 labeled cards sends fewer than 100 statements`() {
        val cards = (1..1_000).map { importedCard(it, labelKeys = setOf(if (it % 2 == 0) "bug" else "docs")) }
        val file =
            importFile(
                columns =
                    cards.chunked(500).mapIndexed {
                        index,
                        columnCards,
                        ->
                        ImportedColumn("Column $index", columnCards)
                    },
            )
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        statistics.isStatisticsEnabled = true
        try {
            statistics.clear()

            importService.importBoard(owner, file)

            assertThat(statistics.prepareStatementCount).isLessThan(100L)
        } finally {
            statistics.isStatisticsEnabled = false
        }
    }
}
