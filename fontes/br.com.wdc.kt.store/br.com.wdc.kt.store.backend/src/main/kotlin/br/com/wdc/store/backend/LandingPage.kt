package br.com.wdc.store.backend

/**
 * The page at `/`: what the WDC Store is, and a card for each browser client, with a link when it is deployed and the
 * command that deploys it when it is not.
 *
 * The page is `landing/index.html` in the resources; this fills in its markers.
 */
internal class LandingPage(
    /** Which clients are there to open: `remote-react`, `remote.react.kotlin`, `native`, `compose`. */
    available: Set<String>,
) {

    companion object {
        val CLIENTS = listOf("remote-react", "remote.react.kotlin", "native", "compose")

        private val TEMPLATE: String by lazy {
            val page = LandingPage::class.java.getResource("/landing/index.html")?.readText()
                ?: error("landing/index.html is missing from the backend's resources")
            // the design tokens' CSS variables, generated from tokens.json
            val tokens = LandingPage::class.java.getResource("/landing/tokens.css")?.readText()
                ?: error("landing/tokens.css is missing from the backend's resources")
            page.replace("{{design-tokens}}", tokens.trimEnd())
        }

    }

    /** The page, ready to send. */
    val html: String = CLIENTS.fold(TEMPLATE) { page, client ->
        page.replace("{{$client}}", if (client in available) "available" else "missing")
    }
}
