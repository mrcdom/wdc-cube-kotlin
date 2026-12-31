package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.net.TrustedProxies
import io.javalin.http.Context
import io.javalin.http.ForbiddenResponse
import java.net.URI

/**
 * Whether a socket may open on the dispatcher's route, checked before the upgrade: refused with `403`, the socket
 * never opens and holds nothing.
 *
 * - Its `Origin`: none (a client that is no browser: a desktop or mobile app), the address the request was sent to
 *   (`Host`: a page of this host, at whatever address a proxy in front gives it), or one the host allows
 *   ([allowOrigins]). A page of another site never opens one, even holding a session id.
 * - With [requireTls], its transport: HTTPS — its own, or the `X-Forwarded-Proto` of a trusted proxy in front — or
 *   a client on this machine (loopback), for development. The connection's key is agreed by an unauthenticated ECDH,
 *   which only TLS keeps from an active attacker on the way.
 *
 * Both are read at each upgrade: the module that holds the policy may change them after its routes were registered.
 */
internal class UpgradePolicy(private val proxies: TrustedProxies) {

    @Volatile
    private var allowedOrigins: (String) -> Boolean = { false }

    @Volatile
    private var tlsRequired = false

    /** The origins of other sites whose pages may open a socket, besides the host's own. */
    fun allowOrigins(allowed: (String) -> Boolean) {
        this.allowedOrigins = allowed
    }

    /** Whether a socket must come over TLS (a client on this machine may always come). */
    fun requireTls(required: Boolean) {
        this.tlsRequired = required
    }

    /** Refuses the upgrade (`403`) of a socket this host does not take. */
    fun check(ctx: Context) {
        val origin = ctx.header("Origin")
        if (origin != null && !sameHost(origin, ctx.header("Host")) && !allowedOrigins(origin)) {
            LOG.warn("WebSocket refused: origin {} is not allowed", origin)
            throw ForbiddenResponse("origin_not_allowed")
        }
        if (tlsRequired && !overTls(ctx)) {
            LOG.warn("WebSocket refused: not over TLS, which the host requires")
            throw ForbiddenResponse("tls_required")
        }
    }

    private fun overTls(ctx: Context): Boolean {
        val peer = ctx.req().remoteAddr
        if (ctx.scheme().equals("https", ignoreCase = true)) return true
        if (proxies.contains(peer)) {
            return ctx.header(FORWARDED_PROTO).equals("https", ignoreCase = true) ||
                isLoopback(proxies.clientAddress(peer, ctx.header(REAL_IP)))
        }
        return isLoopback(peer)
    }

    companion object {
        private val LOG = Log.getLogger("UpgradePolicy")

        /** The header a proxy in front tells the scheme the client used in. */
        const val FORWARDED_PROTO = "X-Forwarded-Proto"

        /** The header a proxy in front tells the client's address in. */
        private const val REAL_IP = "X-Real-IP"

        /** Whether the address is this machine's (IPv4 `127.0.0.0/8`, IPv6 `::1`). */
        fun isLoopback(address: String?): Boolean {
            if (address == null) return false
            return address.startsWith("127.") || address == "::1" || address == "0:0:0:0:0:0:0:1" || address == "[::1]"
        }

        /**
         * Whether [origin] (`scheme://host[:port]`) names the address the request went to ([host], `host` or
         * `host:port`): the same host, and the same port, either one's own or the origin scheme's default.
         */
        fun sameHost(origin: String, host: String?): Boolean {
            if (host.isNullOrBlank()) return false
            val uri = try {
                URI.create(origin.trim())
            } catch (_: IllegalArgumentException) {
                return false
            }
            val scheme = uri.scheme?.lowercase() ?: return false
            val originHost = uri.host ?: return false
            val defaultPort = when (scheme) {
                "https" -> 443
                "http" -> 80
                else -> -1
            }
            val originPort = if (uri.port != -1) uri.port else defaultPort
            val requested = try {
                URI.create("//" + host.trim())
            } catch (_: IllegalArgumentException) {
                return false
            }
            val requestedHost = requested.host ?: return false
            val hostPort = if (requested.port != -1) requested.port else defaultPort
            return originHost.equals(requestedHost, ignoreCase = true) && originPort == hostPort
        }
    }
}
