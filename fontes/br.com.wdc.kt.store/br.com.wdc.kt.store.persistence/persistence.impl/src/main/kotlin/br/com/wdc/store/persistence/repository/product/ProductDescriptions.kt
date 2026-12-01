package br.com.wdc.store.persistence.repository.product

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.safety.Safelist

/**
 * A product's description is HTML — lists, paragraphs, emphasis, links. The views show it as text today, but it is
 * stored only as that markup: whatever else comes (a script, an event handler, an image whose error runs code) is
 * dropped when it is written, so no client that draws it as markup draws something a writer of the catalog put there to
 * run in a buyer's browser.
 */
internal object ProductDescriptions {

    private val ALLOWED: Safelist = Safelist.basic()
    private val AS_GIVEN: Document.OutputSettings = Document.OutputSettings().prettyPrint(false)

    /**
     * The description with only the allowed markup; `null` as it is. Text that is not well-formed UTF-16 (half of a
     * surrogate pair) goes on as it came, for the data guard to refuse: cleaning it would make it look valid.
     */
    fun sanitized(description: String?): String? {
        if (description == null || !wellFormed(description)) return description
        return Jsoup.clean(description, "", ALLOWED, AS_GIVEN)
    }

    private fun wellFormed(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isHighSurrogate()) {
                if (i + 1 >= text.length || !text[i + 1].isLowSurrogate()) return false
                i++
            } else if (c.isLowSurrogate()) {
                return false
            }
            i++
        }
        return true
    }
}
