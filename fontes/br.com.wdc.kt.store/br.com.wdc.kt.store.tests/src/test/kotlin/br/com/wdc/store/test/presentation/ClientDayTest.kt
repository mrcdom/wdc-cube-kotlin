package br.com.wdc.store.test.presentation

import br.com.wdc.store.api.purchase.PurchasesPageQuery.PurchaseSummary
import br.com.wdc.store.api.purchase.ReceiptQuery.Receipt
import br.com.wdc.store.presentation.presenter.restricted.home.structs.PurchaseInfo
import br.com.wdc.store.presentation.presenter.restricted.receipt.structs.ReceiptForm
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.time.Instant

/** A purchase's day is the client's: made in its time zone from the instant the server recorded. */
class ClientDayTest {

    /** 10 p.m. on 12/29/2026 in New York is already 3 a.m. on 12/30 in UTC. */
    private val lateInNewYork = Instant.parse("2026-12-30T03:00:00Z").toEpochMilliseconds()

    private val newYork = TimeZoneContext.System.get("America/New_York")

    @Test
    fun aPurchaseLateAtNight_isOnTheDayItWasWhereTheClientIs() {
        val summary = PurchaseSummary(id = 1, purchasedAt = lateInNewYork, total = 9.5, productNames = listOf("Ball"))

        assertEquals(LocalDate(2026, 12, 29), PurchaseInfo.of(summary, newYork).date)
        assertEquals(LocalDate(2026, 12, 30), PurchaseInfo.of(summary, TimeZone.UTC).date, "the day in UTC is the next")
    }

    @Test
    fun aReceiptLateAtNight_isOnTheDayItWasWhereTheClientIs() {
        val receipt = Receipt(purchaseId = 1, purchasedAt = lateInNewYork, total = 0.0, lines = emptyList())

        assertEquals(LocalDate(2026, 12, 29), ReceiptForm.of(receipt, newYork).date)
        assertEquals(LocalDate(2026, 12, 30), ReceiptForm.of(receipt, TimeZone.UTC).date)
    }
}
