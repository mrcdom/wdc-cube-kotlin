package br.com.wdc.store.nativeui.web.util

import br.com.wdc.store.i18n.Messages
import kotlinx.browser.window
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlin.math.roundToLong

fun productImageUrl(productId: Long): String {
    return "${window.location.origin}/image/product/$productId.png"
}

fun formatPrice(value: Double): String {
    // half up, as the presentation's priceText: 0.125 is 0.13
    val cents = (value * 100).roundToLong()
    val sign = if (cents < 0) "-" else ""
    val abs = kotlin.math.abs(cents)
    val whole = (abs / 100).toString().reversed().chunked(3).joinToString(",").reversed()
    return "$sign$whole.${(abs % 100).toString().padStart(2, '0')}"
}

fun stripHtml(html: String): String {
    return html
        .replace(Regex("<br\\s*/?>"), "\n")
        .replace(Regex("<li>"), "\n• ")
        .replace(Regex("<[^>]+>"), "")
        .replace(Regex("&amp;"), "&")
        .replace(Regex("&lt;"), "<")
        .replace(Regex("&gt;"), ">")
        .replace(Regex("&quot;"), "\"")
        .replace(Regex("&nbsp;"), " ")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}

/**
 * A day in the language's format (MM/DD/YYYY in en-US, DD/MM/YYYY in pt-BR). The presentation already gives the day
 * in the client's time zone, so every view shows the same one.
 */
fun formatDate(date: LocalDate, messages: Messages = pageMessages()): String =
    messages.date(date.year, date.month.number, date.day)

private fun pageMessages(): Messages = messages
