package br.com.wdc.store.view.remote

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.net.TrustedProxies
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.framework.cube.remote.RemoteHosting
import br.com.wdc.framework.cube.remote.javalin.DispatcherController
import br.com.wdc.framework.cube.remote.javalin.DownloadController
import br.com.wdc.framework.cube.remote.javalin.IndexHtmlController
import br.com.wdc.framework.cube.remote.javalin.SessionInitController
import br.com.wdc.store.domain.StoreConfig
import io.javalin.config.JavalinConfig

/**
 * The remote views' host of one server: its hosting of the sessions and its Javalin routes. The server makes one and
 * keeps it, so nothing of it is static and two servers in one process stay apart.
 *
 * Usage in the backend:
 * ```
 * val remoteHost = RemoteHostBootstrap()
 *
 * // During the business context's configuration, before what follows its sessions:
 * remoteHost.configureHosting()
 *
 * // During server configuration:
 * remoteHost.configure(javalinConfig, trustedProxies, allowedOrigins)
 *
 * // During business context startup, until cleanUp runs:
 * remoteHost.start(scheduler, cleanUp)
 * ```
 */
class RemoteHostBootstrap {

    companion object {
        /** The deployment context of the remote view's Kotlin client (`remote.react.kotlin`). */
        const val REMOTE_KOTLIN_CONTEXT = "remote-kotlin"
    }

    @Volatile
    private var hosting: RemoteHosting<RemoteStoreApplication>? = null

    /** The remote view sessions, once [configureHosting] ran; `null` before. */
    fun registry(): RemoteApplicationRegistry? = hosting?.registry()

    /**
     * The sessions of [userId] were ended — here or on another instance: every remote view signed in as that user is
     * signed out, if the user changed since it signed in. Every application is asked, not only those that show the
     * user now: one in the middle of its sign-in answers after it, as whoever it then is.
     */
    fun signOutUser(userId: Long) {
        hosting?.let { RemoteUserSessions(it).userSessionsEnded(userId) }
    }

    /** Notices of the other instances may have been missed: every remote view checks the user it has. */
    fun signOutChangedUsers() {
        hosting?.let { RemoteUserSessions(it).noticesMissed() }
    }

    /**
     * Starts the application registry's background work on [scheduler]: the flush loop and the expiry checker.
     */
    fun start(scheduler: ScheduledExecutor, cleanUp: Defer) {
        hosting!!.registry().init(scheduler, cleanUp)
    }

    /**
     * Makes the hosting of the sessions, once: the limits come from `[server]`: `maxSessions` and
     * `sessionTtlSeconds`; per client address, `sessionsPerAddress` (default 50) sessions alive and
     * `sessionInitsPerMinute` (default 60) session ids a minute. The key that signs the session ids and the addresses is
     * derived from the JWT secret, the same on every instance ([RemoteSigningKey]).
     */
    fun configureHosting(): RemoteApplicationRegistry {
        hosting?.let { return it.registry() }
        val appConfig = StoreConfig.config!!
        val security = RemoteAppSecurity(RemoteSigningKey.from(StoreConfig.jwtSecret))
        val made = RemoteStoreApplication.hosting(security)
            .withLimits(appConfig.getInt("server.maxSessions", -1), appConfig.getInt("server.sessionTtlSeconds", -1))
            // one client address fills its own share of the sessions, not the host
            .withAddressLimits(
                appConfig.getInt("server.sessionsPerAddress", 50),
                appConfig.getInt("server.sessionInitsPerMinute", 60),
            )
        this.hosting = made
        return made.registry()
    }

    /**
     * Registers all the remote host's routes on the given Javalin configuration, at the root and under
     * [REMOTE_KOTLIN_CONTEXT]: the session's id a page asks for before it opens its socket, the socket, the files the
     * sessions offer their clients, and the client's page. `server.requireTls` (default `false`), which a host in
     * production turns on, refuses a socket that came neither over TLS nor through a proxy that ended it.
     *
     * @param proxies the proxies in front whose `X-Real-IP` names a socket's client
     * @param allowedOrigins the origins of other sites whose pages may open a socket (a page of this host always may)
     */
    fun configure(config: JavalinConfig, proxies: TrustedProxies, allowedOrigins: (String) -> Boolean) {
        val appConfig = StoreConfig.config!!
        val registry = configureHosting()
        SessionInitController.configure(config, registry, REMOTE_KOTLIN_CONTEXT, trustedProxies = proxies)
        DispatcherController.configure(
            config,
            registry,
            REMOTE_KOTLIN_CONTEXT,
            trustedProxies = proxies,
            allowedOrigins = allowedOrigins,
            requireTls = appConfig.getBoolean("server.requireTls", false),
        )
        // the files the sessions offer their clients, by the signed addresses they wrote
        DownloadController.configure(config, registry, REMOTE_KOTLIN_CONTEXT)
        // the TypeScript client at the root, the Kotlin one under its context
        IndexHtmlController.configure(config, REMOTE_KOTLIN_CONTEXT)
    }
}
