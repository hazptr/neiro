package neiro.history

import eu.kanade.presentation.history.HistoryUiModel
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Test

class HistoryLabelsTest {

    private val monday = LocalDate(2026, 12, 21)

    @Test
    fun `History's rows have the day over them`() {
        val sunday = LocalDate(2026, 12, 20)
        fun read(id: Long) = HistoryUiModel.Item(mockk { every { this@mockk.id } returns id })
        val rows = listOf(HistoryUiModel.Header(monday), read(1), read(2), HistoryUiModel.Header(sunday), read(3))
        historyDays(rows).values.toList() shouldBe listOf(monday, monday, monday, sunday, sunday)
        historyDays(rows)["history-3"] shouldBe sunday
        historyDays(emptyList()) shouldBe emptyMap()
    }
}
