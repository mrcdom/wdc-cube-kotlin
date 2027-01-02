package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.Scope
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What an application served to remote views shares with every other: the registry of its sessions, how one is made
 * for a client and let go of, and its [RemoteApplicationSupport]. The application keeps only what is its own:
 *
 * ```kotlin
 * class ShopRemoteApplication(id: String, hosting: RemoteHosting<ShopRemoteApplication>) :
 *     ShopApplication(), RemoteApplication {
 *
 *     companion object {
 *         fun hosting(security: RemoteAppSecurity): RemoteHosting<ShopRemoteApplication> =
 *             RemoteHosting(security) { hosting, id -> ShopRemoteApplication(id, hosting) }
 *     }
 *
 *     override val remote = hosting.attach(this, id, content = rootScope)
 *
 *     init {
 *         useHost(remote.clientHost())
 *     }
 *
 *     override fun keepsSessionWithoutConnection() = user != null
 *
 *     override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) =
 *         remote.browser.alertUnexpectedError(logger, message, e)
 *
 *     override fun release() = remote.release { super.release() }
 * }
 * ```
 *
 * Whoever makes the hosting keeps it, as part of the host: nothing of it is static, so two hostings in one process
 * stay apart.
 *
 * @param A the application: a [CubeApplication] that is a [RemoteApplication]
 * @param security what signs the session ids and ciphers the connections
 * @param make makes the application of a new session id, handed this hosting: its constructor calls [attach]
 */
class RemoteHosting<A>(
    security: RemoteAppSecurity,
    private val make: (hosting: RemoteHosting<A>, id: String) -> A,
) where A : CubeApplication, A : RemoteApplication {

    private companion object {
        private val LOG = Log.getLogger("RemoteHosting")
    }

    private val registry = RemoteApplicationRegistry(security, ::create)

    @Volatile
    private var made: (A) -> Unit = {}

    /** The sessions' registry: the host's controllers serve it. */
    fun registry(): RemoteApplicationRegistry = registry

    /**
     * The limits of the sessions, as configuration gives them, before the host takes sessions: at most [maxSessions]
     * at once, when it is above 0; and [sessionTtlSeconds] for a session to wait for its client, when it is 0 or more
     * (`0`: released when the connection closes). A value outside those ranges changes nothing: no limit and
     * [RemoteApplicationSupport.DEFAULT_LIFE_SPAN], unless set before.
     */
    fun withLimits(maxSessions: Int, sessionTtlSeconds: Int): RemoteHosting<A> {
        if (maxSessions > 0) {
            registry.maxSessions = maxSessions
            LOG.info("Session limit configured: maxSessions={}", maxSessions)
        }
        if (sessionTtlSeconds == 0) {
            registry.sessionLifeSpan = Duration.ZERO
            LOG.info("Session TTL disabled: sessions released immediately on disconnect")
        } else if (sessionTtlSeconds > 0) {
            registry.sessionLifeSpan = sessionTtlSeconds.seconds
            LOG.info("Session TTL configured: {}s", sessionTtlSeconds)
        }
        return this
    }

    /**
     * The limits of one client address, as configuration gives them: at most [sessionsPerAddress] sessions alive at
     * once, and [sessionInitsPerMinute] session ids a minute (`0` or less: no limit, each). A client that loops asking
     * for ids and opening sockets then fills its own share, not the host.
     */
    fun withAddressLimits(sessionsPerAddress: Int, sessionInitsPerMinute: Int): RemoteHosting<A> {
        registry.sessionsPerAddress = sessionsPerAddress
        registry.sessionInitsPerMinute = sessionInitsPerMinute
        if (sessionsPerAddress > 0 || sessionInitsPerMinute > 0) {
            LOG.info(
                "Limits per client address: sessionsPerAddress={}, sessionInitsPerMinute={}",
                sessionsPerAddress, sessionInitsPerMinute,
            )
        }
        return this
    }

    /**
     * Runs [made] for each application made, once it is set to start where the client is and before the registry has
     * it: while the registry makes the session, so [made] must not ask the registry for the same id. The application
     * has not navigated yet: it starts with the first message after the handshake.
     */
    fun whenMade(made: (A) -> Unit): RemoteHosting<A> {
        this.made = made
        return this
    }

    /**
     * The support of [app], made in its constructor: it draws [content] (the application's root scope) in the browser's
     * tab, and its session is in this registry. The application keeps it ([RemoteApplication.remote]), installs
     * [RemoteApplicationSupport.clientHost] and is let go of through it ([RemoteApplicationSupport.release]); once the
     * application is made, the hosting starts it where the client is.
     */
    fun attach(app: A, id: String, content: Scope): RemoteApplicationSupport =
        RemoteApplicationSupport(id, app, content, registry.security)

    /**
     * Runs [action] for each live application, for what the host has to ask of each one — to sign out the ones of a
     * user whose access ended, for example. [action] starts its work as an action of the application's own
     * (`launchNavigation`, `launchAction`) and returns: it never waits for the application's turn on the caller's
     * thread. A failure is logged, and the others still run. A snapshot: a session made or released meanwhile may be
     * missing or still in it.
     */
    fun forEachApplication(action: (A) -> Unit) {
        for (app in registry.applications()) {
            @Suppress("UNCHECKED_CAST")
            val hosted = app as A
            try {
                action(hosted)
            } catch (caught: Exception) {
                LOG.warn("Telling remote session {}", RemoteAppSecurity.logName(app.remote.id), caught)
            }
        }
    }

    /**
     * Makes the application of a new session for a client: its life span, then where the client is, from the
     * connection's request ([RemoteApplicationRegistry.getOrCreate]). One that fails to start is let go of, and the
     * connection closes.
     */
    private fun create(id: String, request: Map<String, Any?>): A {
        val app = make(this, id)
        try {
            val session = app.remote
            check(session.id == id) { "The application of session $id says it is ${session.id}" }
            // the id is checked with the registry's key, the session's addresses with its own: they are one
            check(session.security === registry.security) {
                "The application of session $id signs with another key than its registry"
            }
            if (!registry.isImmediateRelease) {
                session.lifeSpan = registry.sessionLifeSpan
                // its first life too: the one it was made with is the default's
                session.extendLife()
            }
            session.startFrom(RemoteApplicationRegistry.initialPath(request))
            made(app)
        } catch (caught: Throwable) {
            try {
                app.release()
            } catch (failure: Throwable) {
                caught.addSuppressed(failure)
            }
            throw caught
        }
        return app
    }
}
