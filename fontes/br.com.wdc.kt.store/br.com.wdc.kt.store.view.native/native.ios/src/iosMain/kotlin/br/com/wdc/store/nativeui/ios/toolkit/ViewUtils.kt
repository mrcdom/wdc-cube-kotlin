package br.com.wdc.store.nativeui.ios.toolkit

import br.com.wdc.store.i18n.Messages
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.dataTaskWithURL
import platform.UIKit.*
import kotlin.math.roundToLong

/**
 * Non-theme utility helpers: formatting, network, and image loading.
 */
object ViewUtils {

    /** Base URL for the backend API (set during app initialization). */
    var baseUrl: String = ""

    fun productImageUrl(productId: Long): String {
        val scale = UIScreen.mainScreen.scale.toInt()
        val size = 160 * scale // ~160pt in pixels
        return "$baseUrl/image/product/$productId.png?size=$size"
    }

    /**
     * Formats a double as a US amount, without the currency sign: "1,199.99"
     */
    fun formatPrice(value: Double): String {
        // half up, as the presentation's priceText: 0.125 is 0.13
        val cents = (value * 100).roundToLong()
        val sign = if (cents < 0) "-" else ""
        val abs = kotlin.math.abs(cents)
        val whole = (abs / 100).toString().reversed().chunked(3).joinToString(",").reversed()
        return "$sign$whole.${(abs % 100).toString().padStart(2, '0')}"
    }

    /**
     * Formats epoch millis as the civil date in UTC, in the format of [messages]' language.
     */
    fun formatDate(epochMs: Long, messages: Messages): String {
        val totalSeconds = epochMs / 1000
        val days = (totalSeconds / 86400).toInt()
        var y = 1970
        var remaining = days
        while (true) {
            val daysInYear = if (isLeapYear(y)) 366 else 365
            if (remaining < daysInYear) break
            remaining -= daysInYear
            y++
        }
        val monthDays = if (isLeapYear(y))
            intArrayOf(31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        else
            intArrayOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)

        var m = 0
        while (m < 12 && remaining >= monthDays[m]) {
            remaining -= monthDays[m]
            m++
        }
        val d = remaining + 1
        return messages.date(year = y, month = m + 1, day = d)
    }

    private fun isLeapYear(year: Int): Boolean =
        (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)

    /**
     * Strip HTML tags, convert <li> to bullet points.
     */
    fun stripHtml(html: String?): String {
        if (html.isNullOrBlank()) return ""
        return html
            .replace(Regex("<li[^>]*>"), "\n• ")
            .replace(Regex("<br\\s*/?>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .trim()
    }

    /**
     * Load image from URL asynchronously and set on UIImageView.
     */
    fun loadImageAsync(imageView: UIImageView, urlString: String) {
        val url = NSURL(string = urlString) ?: return
        NSURLSession.sharedSession.dataTaskWithURL(url) { data, _, _ ->
            if (data != null) {
                val image = UIImage(data = data)
                platform.darwin.dispatch_async(platform.darwin.dispatch_get_main_queue()) {
                    imageView.image = image
                }
            }
        }.resume()
    }
}
