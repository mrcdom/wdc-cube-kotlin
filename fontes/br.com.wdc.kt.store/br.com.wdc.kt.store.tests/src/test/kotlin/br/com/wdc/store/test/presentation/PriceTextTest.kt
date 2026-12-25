package br.com.wdc.store.test.presentation

import br.com.wdc.store.presentation.util.priceText
import kotlin.test.Test
import kotlin.test.assertEquals

/** A price as the views show it. */
class PriceTextTest {

    @Test
    fun aPrice_isInDollars_withTwoDecimals_andGroupedThousands() {
        assertEquals("$0.00", priceText(0.0))
        assertEquals("$1,234.50", priceText(1234.5))
        assertEquals("$1,000,000.00", priceText(1_000_000.0))
        assertEquals("-$3.20", priceText(-3.2))
    }

    @Test
    fun aHalfCent_roundsUp() {
        assertEquals("$0.13", priceText(0.125))
        assertEquals("$0.01", priceText(0.005))
        assertEquals("-$0.12", priceText(-0.125))
    }

    @Test
    fun whatCentsCannotHold_isShownAsTheNumberItIs() {
        assertEquals("\$NaN", priceText(Double.NaN))
        assertEquals("$1.0E300", priceText(1e300))
    }
}
