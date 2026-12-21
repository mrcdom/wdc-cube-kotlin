package br.com.wdc.store.presentation.util

import kotlin.math.abs
import kotlin.math.round

/** A price as the views show it, in dollars with two decimals and grouped thousands: `$1,234.50`. */
fun priceText(value: Double): String {
    // beyond what cents in a Long hold (a typed 1e300): shown as the number it is
    if (!value.isFinite() || abs(value) >= 1e15) return "$$value"
    val cents = round(value * 100).toLong()
    val sign = if (cents < 0) "-" else ""
    val whole = (abs(cents) / 100).toString().reversed().chunked(3).joinToString(",").reversed()
    return "$sign$$whole.${(abs(cents) % 100).toString().padStart(2, '0')}"
}
