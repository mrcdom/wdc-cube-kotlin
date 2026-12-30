package br.com.wdc.store.nativeui.android.toolkit

import android.widget.ImageView
import coil.load
import coil.request.CachePolicy
import android.graphics.drawable.ColorDrawable
import br.com.wdc.store.i18n.Messages
import br.com.wdc.store.nativeui.android.theme.StoreColors
import br.com.wdc.store.nativeui.android.views.RootViewAndroid
import kotlin.math.roundToLong
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number

object ViewUtils {

    var baseUrl: String = ""

    fun productImageUrl(productId: Long): String {
        val density = RootViewAndroid.appContext.resources.displayMetrics.density
        val size = (160 * density).toInt() // ~160dp in pixels
        return "$baseUrl/image/product/$productId.png?size=$size"
    }

    fun formatPrice(value: Double): String {
        // half up, as the presentation's priceText: 0.125 is 0.13
        val cents = (value * 100).roundToLong()
        val sign = if (cents < 0) "-" else ""
        val abs = kotlin.math.abs(cents)
        val whole = (abs / 100).toString().reversed().chunked(3).joinToString(",").reversed()
        return "$sign$whole.${(abs % 100).toString().padStart(2, '0')}"
    }

    /** The client's [date], in the language of [messages]. */
    fun formatDate(messages: Messages, date: LocalDate): String =
        messages.date(year = date.year, month = date.month.number, day = date.day)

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

    fun loadImageAsync(imageView: ImageView, url: String) {
        imageView.load(url) {
            crossfade(150)
            memoryCachePolicy(CachePolicy.ENABLED)
            diskCachePolicy(CachePolicy.ENABLED)
            placeholder(ColorDrawable(StoreColors.SurfaceVariant))
            error(ColorDrawable(StoreColors.SurfaceVariant))
        }
    }
}
