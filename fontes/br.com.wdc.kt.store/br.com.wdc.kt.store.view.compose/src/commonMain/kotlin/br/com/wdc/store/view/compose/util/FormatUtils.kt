package br.com.wdc.store.view.compose.util

import br.com.wdc.store.i18n.Messages
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlin.math.roundToLong

/**
 * Returns the full URL for a product image.
 * Platform-specific: on web uses window.location.origin, on iOS uses configured base URL.
 */
expect fun productImageUrl(productId: Long): String

fun formatPrice(value: Double): String {
    // half up, as the presentation's priceText: 0.125 is 0.13
    val cents = (value * 100).roundToLong()
    val sign = if (cents < 0) "-" else ""
    val abs = kotlin.math.abs(cents)
    val whole = (abs / 100).toString().reversed().chunked(3).joinToString(",").reversed()
    return "$sign$whole.${(abs % 100).toString().padStart(2, '0')}"
}

/**
 * A day in the language's order ([Messages.date]: MM/DD/YYYY in US English). The presentation gives the day in the
 * client's time zone, so every view shows the same day.
 */
fun formatDate(date: LocalDate, messages: Messages): String =
    messages.date(year = date.year, month = date.month.number, day = date.day)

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
