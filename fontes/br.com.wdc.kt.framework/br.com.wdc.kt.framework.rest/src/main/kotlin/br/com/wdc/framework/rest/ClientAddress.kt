package br.com.wdc.framework.rest

import br.com.wdc.framework.commons.net.TrustedProxies
import io.javalin.config.JavalinConfig

/**
 * The client's address on every route of a server: what `ctx.ip()` answers, and so what an action's per-address limit
 * counts. Behind a proxy, the address that connects is the proxy's; the proxy tells the client's in [HEADER], which it
 * overwrites. That header is believed only on a connection from one of the [TrustedProxies]: from anyone else, it is
 * whatever the client sent.
 *
 * ```kotlin
 * Javalin.create { config -> ClientAddress.install(config, TrustedProxies(listOf("172.30.0.0/24"))) }
 * ```
 */
object ClientAddress {

    /** The header a proxy in front overwrites with the address that connected to it. */
    const val HEADER = "X-Real-IP"

    /** Makes `ctx.ip()` the client's address, by [proxies], on every route of [config]. */
    fun install(config: JavalinConfig, proxies: TrustedProxies) {
        config.contextResolver.ip = { ctx ->
            val peer = ctx.req().remoteAddr
            proxies.clientAddress(peer, ctx.header(HEADER)) ?: peer
        }
    }
}
