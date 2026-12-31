package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.net.TrustedProxies
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import io.javalin.config.JavalinConfig
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/**
 * Bootstrap module for a single remote application.
 *
 * Each application creates its own module with its own security, registry, and context paths. The backend calls
 * `configure`/`start` on each module.
 *
 * Example:
 * ```
 * val security = RemoteAppSecurity(signingKey)
 * val registry = RemoteHosting(security) { hosting, id -> MyApplication(id, hosting) }.registry()
 * val module = RemoteHostModule(registry, "store", "admin")
 *
 * // During Javalin configuration:
 * module.configure(javalinConfig)
 *
 * // During startup: the registry's flush and expiry run on the server's scheduler, until cleanUp runs
 * module.start(scheduler, cleanUp)
 * ```
 *
 * @param proxies the proxies in front whose `X-Real-IP` names a socket's client; from any other socket, the header is
 *   not believed
 */
class RemoteHostModule(
    /** The registry of the application's sessions. */
    val registry: RemoteApplicationRegistry,
    private val proxies: TrustedProxies,
    vararg contextPaths: String,
) {

    /** Believes no `X-Real-IP`: each socket's address is its client's. */
    constructor(registry: RemoteApplicationRegistry, vararg contextPaths: String) :
        this(registry, TrustedProxies.NONE, *contextPaths)

    /** The registry's security: the key that signs its session ids and addresses. */
    val security: RemoteAppSecurity = registry.security

    private val contextPaths: Array<String> = arrayOf(*contextPaths)

    @Volatile
    private var allowedOrigins: (String) -> Boolean = { false }

    @Volatile
    private var tlsRequired = false

    /**
     * The origins of other sites whose pages may open a socket here (an app's own origin: `tauri://localhost`, a
     * WebView's): a page of this host, and a client that is no browser (it sends no `Origin`), always may; any other
     * is refused before the upgrade. None by default.
     */
    fun withAllowedOrigins(allowed: (String) -> Boolean): RemoteHostModule {
        this.allowedOrigins = allowed
        return this
    }

    /**
     * Whether a socket must come over TLS — its own, or a trusted proxy's in front (`X-Forwarded-Proto`); a client on
     * this machine may always come, for development. The connection's key is agreed by an unauthenticated ECDH: only
     * TLS keeps an active attacker on the way from reading and changing it, so a host in production requires it. Off
     * by default.
     */
    fun withTlsRequired(required: Boolean): RemoteHostModule {
        this.tlsRequired = required
        return this
    }

    /**
     * Registers all routes (WebSocket dispatcher, index.html headers, session init, downloads) for this module, at the
     * root and under each of its context paths.
     */
    fun configure(config: JavalinConfig) {
        DispatcherController.configure(
            config,
            registry,
            *contextPaths,
            trustedProxies = proxies,
            allowedOrigins = allowedOrigins,
            requireTls = tlsRequired,
        )
        IndexHtmlController.configure(config, *contextPaths)
        SessionInitController.configure(config, registry, *contextPaths, trustedProxies = proxies)
        DownloadController.configure(config, registry, *contextPaths)
    }

    /**
     * Starts the application registry's background work on [scheduler]: the flush loop and the expiry checker.
     * [cleanUp] stops them.
     */
    fun start(scheduler: ScheduledExecutor, cleanUp: Defer) {
        registry.init(scheduler, cleanUp)
    }

    companion object {

        private val LOG = Log.getLogger("RemoteHostModule")

        /**
         * The context paths of the frontends built under [deploymentDir]: the names of its folders that start with
         * [prefix] (`"remote."` for the remote shells), in no given order. None when the folder is missing or cannot
         * be read, which is logged.
         */
        fun contextPathsUnder(deploymentDir: Path, prefix: String): Array<String> {
            if (!deploymentDir.isDirectory()) {
                LOG.warn("Deployment directory not found: $deploymentDir — no context paths registered")
                return emptyArray()
            }
            return try {
                Files.list(deploymentDir).use { folders ->
                    val paths = folders.filter { it.isDirectory() }
                        .map { it.name }
                        .filter { it.startsWith(prefix) }
                        .toList()
                        .toTypedArray()
                    LOG.info("Discovered frontend context paths: ${paths.contentToString()}")
                    paths
                }
            } catch (e: IOException) {
                LOG.warn("Failed to scan deployment directory: $deploymentDir", e)
                emptyArray()
            }
        }
    }
}
