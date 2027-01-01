package br.com.wdc.framework.rest

import br.com.wdc.framework.api.Api
import io.javalin.config.JavalinConfig
import io.javalin.http.Context
import io.javalin.http.HandlerType
import java.net.URI
import java.net.URISyntaxException

/**
 * A server's CORS: a page of an allowed origin gets the headers that let it read the answers; one of another origin
 * gets none — its browser then keeps the answer from it — but the request is served, as the specification has it,
 * rather than refused (Javalin's own plugin answers 400 to an origin it does not list).
 *
 * A request whose `Origin` is the server's own — the host and port it was sent to, its `Host` header, as a proxy in
 * front passes it — is not cross-origin: a page served from here loads its scripts and calls its API at whatever
 * address the server is reached, without that address among the allowed ones.
 *
 * The allowed origins ([CorsSettings.allowedHosts]) are compared by their parts, the scheme's default port filled in
 * (`https://x:443` is `https://x`): an origin as the browser sends it (`scheme://host[:port]`, `tauri://localhost`); a
 * host without a scheme means `https`; `*.example.org` (or the same after `https://`) allows the subdomains of
 * `example.org` on https at its default port, not the domain itself. The preflight (`OPTIONS` with
 * `Access-Control-Request-Method`) is answered here, 204, for any path, before routing.
 *
 * ```kotlin
 * Javalin.create { config ->
 *     Cors(CorsSettings(allowAll = false, allowedHosts = listOf("https://app.example"), allowCredentials = true))
 *         .configure(config)
 * }
 * ```
 */
class Cors(private val settings: CorsSettings) {

    fun configure(config: JavalinConfig) {
        config.routes.before { ctx -> addHeaders(ctx) }
        // the preflight: answered here, for any path, before routing (which would answer 404 to an OPTIONS)
        config.routes.before { ctx ->
            if (ctx.method() == HandlerType.OPTIONS && ctx.header("Access-Control-Request-Method") != null) {
                ctx.status(204)
                ctx.skipRemainingHandlers()
            }
        }
    }

    private fun addHeaders(ctx: Context) {
        if (!settings.allowAll) {
            // the answer depends on the Origin, which a cache must tell apart: also an answer to a request with none,
            // or with one refused
            addVary(ctx, "Origin")
        }
        val origin = ctx.header("Origin")
        if (origin == null || isSameOrigin(origin, ctx.header("Host")) ||
            !(settings.allowAll || allows(origin, settings.allowedHosts))
        ) {
            return
        }
        ctx.header("Access-Control-Allow-Origin", if (settings.allowAll) "*" else origin)
        // an action's answer says what the server took: unless exposed, a page of another origin cannot read it
        ctx.header("Access-Control-Expose-Headers", Api.SERVER_TIMING_HEADER)
        if (settings.allowCredentials) {
            ctx.header("Access-Control-Allow-Credentials", "true")
        }
        if (ctx.method() == HandlerType.OPTIONS) {
            ctx.header("Access-Control-Allow-Methods", ALLOWED_METHODS)
            ctx.header("Access-Control-Request-Headers")?.let { ctx.header("Access-Control-Allow-Headers", it) }
            ctx.header("Access-Control-Max-Age", "600")
        }
    }

    companion object {

        private const val ALLOWED_METHODS = "GET, POST, PUT, PATCH, DELETE, OPTIONS"

        /**
         * Adds [header] to the answer's `Vary`, after what it holds already, once: a `Vary` put on an answer goes
         * through here, so none takes another's place.
         */
        fun addVary(ctx: Context, header: String) {
            val res = ctx.res()
            val vary = res.getHeader("Vary")
            if (vary.isNullOrBlank()) {
                res.setHeader("Vary", header)
                return
            }
            for (listed in vary.split(",")) {
                if (listed.trim().equals(header, ignoreCase = true) || listed.trim() == "*") return
            }
            res.setHeader("Vary", "$vary, $header")
        }

        /**
         * Whether [origin], a request's `Origin`, is one of [allowed] (see the class for their forms): for what else a
         * page of another site may reach, such as a remote view's socket. An entry that is no origin allows nothing.
         */
        fun allows(origin: String?, allowed: List<String>): Boolean {
            val sent = Origin.parse(origin, asEntry = false) ?: return false
            return allowed.any { entry -> Origin.parse(withScheme(entry), asEntry = true)?.matches(sent) == true }
        }

        /**
         * Whether [origin] (`scheme://host[:port]`) names the address the request was sent to ([host], its `Host`
         * header, `host[:port]`): the same host, and the same port, either one's own or the origin scheme's default.
         */
        internal fun isSameOrigin(origin: String?, host: String?): Boolean {
            val sent = Origin.parse(origin, asEntry = false)
            if (sent == null || sent.port < 0 || host.isNullOrBlank()) return false
            val requested = try {
                URI("//" + host.trim())
            } catch (_: URISyntaxException) {
                return false
            }
            val requestedHost = requested.host ?: return false
            val port = if (requested.port >= 0) requested.port else defaultPortOf(sent.scheme)
            return sent.host.equals(requestedHost, ignoreCase = true) && sent.port == port
        }

        /** Why [entry] cannot be an allowed origin, or `null` when it can. */
        internal fun refusalOf(entry: String?): String? {
            if (entry != null && Origin.parse(withScheme(entry), asEntry = true) != null) return null
            if (entry != null && "*" in entry) return "Not a valid origin: '$entry' (a wildcard is only for https, with no port written)"
            return "Not a valid origin: '$entry' (scheme://host[:port], or a host for https)"
        }

        private fun withScheme(entry: String): String {
            val listed = entry.trim()
            return if ("://" in listed) listed else "https://$listed"
        }

        private fun defaultPortOf(scheme: String): Int = when (scheme) {
            "https" -> 443
            "http" -> 80
            else -> -1
        }
    }

    /**
     * An origin by its parts: the scheme and the host in lower case, and the port, the scheme's default when none is
     * written (`-1` for a scheme with none, an application's own such as `tauri`); the host starts with `*.` in an
     * allowed origin that stands for subdomains.
     */
    private data class Origin(val scheme: String, val host: String, val port: Int) {

        fun matches(sent: Origin): Boolean {
            if (scheme != sent.scheme || port != sent.port) return false
            if (!host.startsWith("*.")) return host == sent.host
            val domain = host.substring(1) // ".example.org"
            return sent.host.endsWith(domain) && sent.host.length > domain.length
        }

        companion object {
            fun parse(text: String?, asEntry: Boolean): Origin? {
                if (text.isNullOrBlank() || text == "null" || text.any(Character::isWhitespace)) return null
                val wildcard = asEntry && "://*." in text
                if ("*" in text && !wildcard) return null
                val uri = try {
                    // "*." is no valid host for URI: a stand-in, put back after
                    URI(if (wildcard) text.replace("://*.", "://wildcard.") else text)
                } catch (_: URISyntaxException) {
                    return null
                }
                if (uri.scheme == null || uri.host == null || uri.rawUserInfo != null ||
                    !uri.rawPath.isNullOrEmpty() || uri.rawQuery != null || uri.rawFragment != null
                ) {
                    return null
                }
                val scheme = uri.scheme.lowercase()
                var host = uri.host.lowercase()
                if (wildcard) {
                    // a wildcard stands for subdomains on https, at its default port: http://*.x would let anyone on
                    // the network answer as one of them, and a port pins what the wildcard leaves open
                    if (scheme != "https" || uri.port >= 0) return null
                    val domain = host.substring("wildcard.".length)
                    if (domain.isEmpty() || domain.startsWith(".") || domain.endsWith(".")) return null
                    host = "*.$domain"
                }
                return Origin(scheme, host, if (uri.port >= 0) uri.port else defaultPortOf(scheme))
            }
        }
    }
}
