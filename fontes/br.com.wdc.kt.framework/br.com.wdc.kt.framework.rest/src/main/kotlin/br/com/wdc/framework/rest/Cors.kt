package br.com.wdc.framework.rest

import io.javalin.config.JavalinConfig
import io.javalin.http.Context
import io.javalin.http.HandlerType
import io.javalin.http.HttpStatus
import java.net.URI

/**
 * CORS on a Javalin server, as [CorsOptions] describes it. Javalin's bundled plugin does the same, with two
 * differences that matter:
 *
 * - **A request from the server's own origin is not a CORS request.** Browsers send `Origin` on same-origin requests
 *   too (module scripts, `fetch` with a body): those pass untouched, whatever the allowed origins are. The plugin
 *   refused them with 400 unless the server's own origin was listed, so a server on another host or port broke its
 *   own pages. The server's origin is the request's `Host`.
 * - **A request from an origin not allowed is answered without the CORS headers**, as the CORS specification has it:
 *   the browser hides the answer from the page. The plugin answered 400, which hid the request from the server's
 *   logic too, and from same-origin callers that happened to send `Origin`.
 *
 * The preflight (`OPTIONS`) is answered before the routes and security: it names the methods the server takes
 * ([CorsOptions.allowMethods]) and accepts the headers the browser asks for, and an `OPTIONS` without a route answers
 * 204.
 *
 * ```kotlin
 * Javalin.create { config ->
 *     Cors.install(config) { allowOrigins("https://app.example"); allowCredentials = true }
 * }
 * ```
 * Installed for the whole server, it covers the actions' routes ([JavalinApiRoutes]) and whatever else the server
 * serves.
 */
class Cors private constructor(private val options: CorsOptions, private val exposedHeaders: List<String>) {

    companion object {
        /** Installs CORS on [config], configured by [block]. */
        fun install(config: JavalinConfig, block: CorsOptions.() -> Unit) = install(config, CorsOptions().apply(block))

        /** Installs CORS on [config] as [options] says, exposing also [extraExposedHeaders]. */
        fun install(config: JavalinConfig, options: CorsOptions, extraExposedHeaders: List<String> = emptyList()) {
            Cors(options, (options.exposedHeaders + extraExposedHeaders).distinct()).register(config)
        }

        /**
         * Adds [name] to the response's `Vary`, after what is already there and once only, whatever its case: CORS
         * writes `Origin` there, and a route that varies by another header (`Accept-Encoding`, say) must not take it
         * away, or a shared cache serves one origin's copy to another.
         */
        fun addVary(ctx: Context, name: String) {
            ctx.header("Vary", varyWith(ctx.res().getHeader("Vary"), name))
        }

        internal fun varyWith(vary: String?, name: String): String =
            if (vary.isNullOrBlank()) name
            else if (vary.split(',').any { it.trim().equals(name, ignoreCase = true) }) vary
            else "$vary, $name"

        private val DEFAULT_PORTS = mapOf("http" to 80, "https" to 443)

        /**
         * Why [entry] cannot be an allowed origin, or null when it can. An entry is an origin, `scheme://host[:port]`,
         * or a host alone, taken as https; `*.` before the host stands for its subdomains, on https at its default
         * port. A path, a query, a fragment or a user is refused: the browser's `Origin` never has them, so such an
         * entry would match nothing, and `https://x/admin` would read as narrower than the whole origin it allows.
         */
        fun refusalOf(entry: String): String? {
            val withScheme = if ("://" in entry) entry else "https://$entry"
            if (parse(withScheme, asEntry = true) != null) return null
            // read leniently, it is an origin with something after it: that is what is wrong, wildcard or not
            return if ("://*." in withScheme && parse(withScheme) == null) {
                "Not a valid origin: '$entry' (a wildcard is only for https, with no port written)"
            } else {
                "Not a valid origin: '$entry' (an origin is scheme://host[:port], with no path, query, fragment or user)"
            }
        }

        /**
         * Whether [origin], a request's `Origin`, is one of [entries] (allowed origins, as [refusalOf] reads them): for
         * what else a page of another site may reach, as the remote view's socket. An entry that is no origin allows
         * nothing.
         */
        fun allows(origin: String, entries: Collection<String>): Boolean {
            val parsed = parse(origin) ?: return false
            return entries.any { entry ->
                refusalOf(entry) == null &&
                    parse(if ("://" in entry) entry else "https://$entry", asEntry = true)?.matches(parsed) == true
            }
        }

        private fun parse(text: String, asEntry: Boolean = false): Origin? {
            if (text == "null") return null
            // "*." is not a valid host for URI: parse a stand-in and put the wildcard back
            val wildcard = "://*." in text
            val uri = runCatching { URI(if (wildcard) text.replace("://*.", "://wildcard.") else text) }.getOrNull()
                ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (asEntry && (!uri.rawPath.isNullOrEmpty() || uri.rawQuery != null || uri.rawFragment != null ||
                    uri.rawUserInfo != null)
            ) {
                return null
            }
            // a scheme with no default port (an app's own, like tauri://) and no port written: -1, compared as is
            val port = if (uri.port >= 0) uri.port else DEFAULT_PORTS[scheme] ?: -1
            // a wildcard stands for subdomains on https, at its default port: "http://*.x" would let anyone on the
            // network answer as one of them, and a port pins what the wildcard leaves open
            if (wildcard && (scheme != "https" || uri.port >= 0)) return null
            return Origin(scheme, if (wildcard) "*." + host.removePrefix("wildcard.") else host, port)
        }
    }

    /** An origin as its parts; [host] may start with `*.` (any subdomain) in an allowed origin. */
    private data class Origin(val scheme: String, val host: String, val port: Int) {
        fun matches(other: Origin): Boolean {
            if (scheme != other.scheme || port != other.port) return false
            if (!host.startsWith("*.")) return host == other.host
            return other.host.endsWith(host.substring(1))
        }
    }

    private val allowed: List<Origin> = options.origins.map { entry ->
        refusalOf(entry)?.let { throw IllegalArgumentException(it) }
        parse(if ("://" in entry) entry else "https://$entry", asEntry = true)!!
    }

    init {
        require(options.anyOrigin || allowed.isNotEmpty() || options.reflectClientOrigin) {
            "CORS needs allowed origins, anyOrigin() or reflectClientOrigin"
        }
        require(!(options.anyOrigin && options.allowCredentials)) {
            "anyOrigin() does not combine with allowCredentials (browsers refuse it): use reflectClientOrigin"
        }
    }

    private fun register(config: JavalinConfig) {
        config.routes.before(options.path) { ctx -> handle(ctx) }
        config.routes.after(options.path) { ctx ->
            // CORS is on: an OPTIONS with no route of its own is a preflight, and it is answered
            if (ctx.method() == HandlerType.OPTIONS &&
                (ctx.status() == HttpStatus.NOT_FOUND || ctx.status() == HttpStatus.METHOD_NOT_ALLOWED)
            ) {
                ctx.result("").status(HttpStatus.NO_CONTENT)
            }
        }
    }

    private fun handle(ctx: Context) {
        // the answer depends on the Origin, unless any origin may read it: a shared cache keeps one copy per Origin,
        // the copy for a request without one included, which another page's request must not be served
        if (!options.anyOrigin) addVary(ctx, "Origin")
        val originHeader = ctx.header("Origin") ?: return
        val origin = parse(originHeader) ?: return
        if (isSameOrigin(ctx, origin)) return

        val allowOrigin = when {
            options.anyOrigin -> "*"
            options.reflectClientOrigin -> originHeader
            allowed.any { it.matches(origin) } -> originHeader
            // not allowed: no CORS headers, and the browser hides the answer from the page
            else -> return
        }

        if (ctx.method() == HandlerType.OPTIONS) {
            var requested = false
            ctx.header("Access-Control-Request-Headers")?.let { ctx.header("Access-Control-Allow-Headers", it); requested = true }
            if (ctx.header("Access-Control-Request-Method") != null) {
                ctx.header("Access-Control-Allow-Methods", options.allowMethods.joinToString(", "))
                requested = true
            }
            if (requested && options.maxAge >= 0) ctx.header("Access-Control-Max-Age", options.maxAge.toString())
        }
        ctx.header("Access-Control-Allow-Origin", allowOrigin)
        if (options.allowCredentials) ctx.header("Access-Control-Allow-Credentials", "true")
        if (exposedHeaders.isNotEmpty()) ctx.header("Access-Control-Expose-Headers", exposedHeaders.joinToString(","))
    }

    /** Whether [origin] is the server's own: its host and port are the ones the request was sent to. */
    private fun isSameOrigin(ctx: Context, origin: Origin): Boolean {
        val (host, port) = splitAuthority(ctx.header("Host") ?: return false) ?: return false
        return host.equals(origin.host, ignoreCase = true) && (port ?: DEFAULT_PORTS[origin.scheme]) == origin.port
    }

    private fun splitAuthority(authority: String): Pair<String, Int?>? {
        val bracket = authority.lastIndexOf(']')
        val colon = authority.lastIndexOf(':')
        return if (colon > bracket) {
            authority.substring(0, colon) to (authority.substring(colon + 1).toIntOrNull() ?: return null)
        } else {
            authority to null
        }
    }
}
