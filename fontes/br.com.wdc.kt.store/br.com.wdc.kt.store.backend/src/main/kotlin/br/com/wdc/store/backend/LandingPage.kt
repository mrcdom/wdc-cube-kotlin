package br.com.wdc.store.backend

/**
 * The page at `/`: what the WDC Store is, and a card for each browser client, with a link when it is deployed and the
 * command that deploys it when it is not. On a local run without `security.jwt.secret` (the key made at startup), it
 * warns that a restart signs everyone out.
 *
 * The page is `landing/index.html` in the resources; this fills in its markers.
 */
internal class LandingPage(
    /** Which clients are there to open: `remote-react`, `remote-kotlin`, `native`, `compose`. */
    available: Set<String>,
    /** The key that signs the sessions was made at startup (`security.insecure = true`, no secret). */
    keyMadeAtStartup: Boolean,
) {

    companion object {
        val CLIENTS = listOf("remote-react", "remote-kotlin", "native", "compose")

        private val TEMPLATE: String by lazy {
            val page = LandingPage::class.java.getResource("/landing/index.html")?.readText()
                ?: error("landing/index.html is missing from the backend's resources")
            // the design tokens' CSS variables, generated from tokens.json
            val tokens = LandingPage::class.java.getResource("/landing/tokens.css")?.readText()
                ?: error("landing/tokens.css is missing from the backend's resources")
            page.replace("{{design-tokens}}", tokens.trimEnd())
        }

        private const val SECURITY_WARNING = """<p class="warning"><strong>Local run</strong> (no
      <code>security.jwt.secret</code> in <code>config/application.toml</code>): a key made at startup signs the
      sessions, so a restart signs everyone out, and no other instance can join this one.</p>"""
    }

    /** The page, ready to send. */
    val html: String = CLIENTS.fold(TEMPLATE) { page, client ->
        page.replace("{{$client}}", if (client in available) "available" else "missing")
    }.replace("{{security-warning}}", if (keyMadeAtStartup) SECURITY_WARNING else "")
}
