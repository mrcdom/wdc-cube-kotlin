package br.com.wdc.store.view.remote.react.kotlin.util

import br.com.wdc.store.i18n.formatDateUnavailable
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number

/**
 * The image of a product. The host serves it at the root (`/image/product/<id>.png`), whatever context served this
 * page, so the path is absolute (the TypeScript client, served at the root, uses `./image/...`).
 */
fun productImagePath(productId: Any?): String = "/image/product/$productId.png"

/** A money amount as `1,234.50` (US English, at least two decimals), without the currency sign. */
fun formatPrice(value: Double?): String {
    if (value == null || value.isNaN()) return ""
    return value.asDynamic().toLocaleString("en-US", js("({minimumFractionDigits: 2})")) as String
}

/**
 * A day the scope carries (already the client's day) in the page's language: MM/DD/YYYY in en-US, DD/MM/YYYY in
 * pt-BR.
 */
fun formatDate(date: LocalDate?): String {
    if (date == null) return messages.formatDateUnavailable()
    return messages.date(date.year, date.month.number, date.day)
}

/** A product description (HTML) as plain text: line breaks and bullets kept. */
fun stripHtml(html: String): String = html
    .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
    .replace(Regex("<li>", RegexOption.IGNORE_CASE), "\n• ")
    .replace(Regex("<[^>]+>"), "")
    .replace("&amp;", "&")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&nbsp;", " ")
    .replace(Regex("\n{3,}"), "\n\n")
    .trim()
