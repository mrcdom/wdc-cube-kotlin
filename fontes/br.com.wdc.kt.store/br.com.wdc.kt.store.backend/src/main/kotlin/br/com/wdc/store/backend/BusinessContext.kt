package br.com.wdc.store.backend

import br.com.wdc.framework.api.security.CryptoProvider
import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.api.server.ApiDispatcher
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.api.server.ApiTasks
import br.com.wdc.framework.auth.AuthenticationServiceImpl
import br.com.wdc.framework.auth.JwtSecretFile
import br.com.wdc.framework.auth.JwtSecretRule
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.concurrent.ThreadScheduledExecutor
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.domain.config.AppConfig
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.rest.StoreApiRoutes
import br.com.wdc.store.backend.cluster.ClusterKey
import br.com.wdc.store.backend.cluster.ClusterMesh
import br.com.wdc.store.backend.cluster.StoreCluster
import br.com.wdc.store.backend.observability.Observability
import br.com.wdc.store.backend.supports.SqlDataSourceSupport
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.persistence.StoreRepositoryBootstrap
import br.com.wdc.store.scripts.sgbd.DBCreate
import br.com.wdc.store.view.remote.RemoteHostBootstrap
import io.javalin.config.JavalinConfig
import javax.sql.DataSource

/**
 * The context of the server whose remote views [remoteHost] hosts.
 *
 * @param remoteHost the remote views' host of the server this context belongs to
 */
class BusinessContext(private val remoteHost: RemoteHostBootstrap) {

    companion object {
        /**
         * The secret the server signs with: the configured one, or the work directory's own, made on the first start
         * ([JwtSecretFile]) — but not for a mesh (`cluster.peers`), whose instances must all have the same one. A weak
         * one is refused ([JwtSecretRule]): anyone could make tokens.
         */
        internal fun jwtSecretOf(config: AppConfig): String {
            val configured = config.get("security.jwt.secret")
            check(config.getList("cluster.peers").isEmpty() || !configured.isNullOrBlank()) {
                "cluster.peers needs security.jwt.secret, the same on every instance: the instances accept each " +
                    "other's tokens and prove to each other a key derived from it"
            }
            return JwtSecretRule.require(JwtSecretFile.ensure(config))
        }
    }

    /** The module's DataSource, once [configure] ran; `null` before. */
    @Volatile
    var dataSource: DataSource? = null
        private set

    @Volatile
    private var apiRegistry: ApiRegistry? = null

    @Volatile
    private var apiDispatcher: ApiDispatcher? = null

    /** The mesh to the other instances; `null` without `cluster.peers`. */
    @Volatile
    var cluster: StoreCluster? = null
        private set

    /** The metrics and health checks; set by [configure]. */
    lateinit var observability: Observability
        private set

    /** What runs the background work, from [configure] until its clean-up. */
    @Volatile
    private var scheduler: ThreadScheduledExecutor? = null

    /** The addresses of `cluster.peers`, connected to once the server is up ([startCluster]). */
    private var peers: List<String> = listOf()

    /**
     * Publishes the store's actions at `<prefix>/api`, and their OpenAPI document at `<prefix>/openapi.json`; after
     * [configure].
     */
    fun configureApi(config: JavalinConfig, prefix: String) {
        StoreApiRoutes.configure(config, prefix.removePrefix("/").ifEmpty { null }, apiDispatcher!!)
    }

    fun configure(cleanUp: Defer) {
        try {
            // loaded from the work directory by BackendServer.main
            val config = StoreConfig.config!!
            // before anything opens: a server that would refuse its secret stops without touching the database
            val jwtSecret = jwtSecretOf(config)
            this.peers = config.getList("cluster.peers")

            // CryptoProvider is required by PasswordUtil (used by the presentation layer on login)
            CryptoProvider.BEAN.set(JceCryptoProvider())
            cleanUp.push { CryptoProvider.BEAN.set(null) }

            // The background work: the remote sessions' flush and expiry, the eviction of expired sessions, the tasks
            // of the actions, and the presenters' timers (ScheduledExecutor.BEAN)
            val scheduler = ThreadScheduledExecutor.ofVirtualThreads("ScheduledTasks")
            this.scheduler = scheduler
            ScheduledExecutor.BEAN.set(scheduler)
            cleanUp.push {
                scheduler.close()
                ScheduledExecutor.BEAN.set(null)
                this.scheduler = null
            }

            val dataSourceSupport = SqlDataSourceSupport(config, StoreConfig.dataDir)
            val dataSource = dataSourceSupport.init(cleanUp)
            this.dataSource = dataSource
            cleanUp.push { this.dataSource = null }

            // The module's DataSource is injected into the bootstrap (no global holder): it binds this module's
            // DSLContext and TransactionService to this DataSource.
            StoreRepositoryBootstrap.initialize(dataSource, dataSourceSupport.logSql, dataSourceSupport.dialect, cleanUp)

            // Schema: creates what is missing and seeds a new database; database.reset clears the rows and seeds again.
            dataSource.connection.use { connection ->
                val command = DBCreate().withConnection(connection)
                if (config.getBoolean("database.reset", false)) {
                    command.withReset()
                }
                command.run()
            }

            // The store's actions: what the web server publishes at /api and what the presenters here call
            val apiRegistry = StoreApiImpls.start(cleanUp)
            this.apiRegistry = apiRegistry

            StoreConfig.Internals.setJwtSecret(jwtSecret)

            // first, so that what the rest counts from its start reaches /metrics; it follows the remote view sessions
            observability = Observability(
                token = config.get("management.token")?.takeIf { it.isNotBlank() },
                dataSource = dataSource,
                remoteApps = remoteHost.configureHosting(),
                cluster = { cluster },
            )
            observability.start(cleanUp)

            val cluster = createCluster(jwtSecret, cleanUp)
            StoreRepositoryBootstrap.initializeSecurity(
                jwtSecret = jwtSecret,
                scheduler = scheduler,
                refreshTokenTtlDays = StoreConfig.refreshTokenTtlDays,
                cleanUp = cleanUp,
                events = cluster?.sessionEvents,
            )
            followUsersFromRemoteViews(cleanUp)

            // an action that reports runs as a task, on the server's scheduler, for a client that prefers one. Made
            // last, so that it closes first: its tasks are cancelled and waited for while the data source, the
            // repositories, the authentication and the scheduler they run on are still there
            val tasks = ApiTasks(scheduler)
            cleanUp.push { tasks.close() }
            this.apiDispatcher = ApiDispatcher(StoreApiImpls.invokerOf(apiRegistry), StoreApi.ALL, tasks)
            cleanUp.push {
                this.apiRegistry = null
                this.apiDispatcher = null
            }
        } catch (e: Exception) {
            throw IllegalStateException("Failed to configure store backend context", e)
        }
    }

    /**
     * Makes the remote views follow their user: when a user's sessions are ended — here or on another instance — the
     * remote views signed in as that user are signed out, if the user changed; when notices may have been missed, every
     * remote view checks its user. A remote view holds no session of the API that could be refused instead.
     */
    private fun followUsersFromRemoteViews(cleanUp: Defer) {
        val auth = AuthenticationService.BEAN.getOrNull() as? AuthenticationServiceImpl ?: return
        val ended = auth.onUserSessionsEnded(remoteHost::signOutUser)
        val missed = auth.onNoticesMissed(remoteHost::signOutChangedUsers)
        cleanUp.push { ended.close() }
        cleanUp.push { missed.close() }
    }

    /**
     * The mesh to the other instances, when `cluster.peers` names them; it tells them, and learns from them, the
     * sessions and the product images that change. Their proof of being one of them is a key derived from the JWT
     * secret, so the mesh needs it.
     */
    private fun createCluster(jwtSecret: String, cleanUp: Defer): StoreCluster? {
        if (peers.isEmpty()) return null
        val mesh = ClusterMesh(ClusterKey.from(jwtSecret))
        cleanUp.push { mesh.close() }
        val cluster = StoreCluster(mesh)
        val images = cluster.shareImageChanges()
        cleanUp.push { images.close() }
        this.cluster = cluster
        cleanUp.push { this.cluster = null }
        return cluster
    }

    /** Adds the mesh's route, and has it tell the remote view sessions made here (once the remote host is configured). */
    fun configureCluster(config: JavalinConfig, cleanUp: Defer) {
        val cluster = this.cluster ?: return
        cluster.mesh.configure(config)
        val registry = remoteHost.registry()
        if (registry != null) {
            val remoteSessions = cluster.shareRemoteSessions(registry)
            cleanUp.push { remoteSessions.close() }
        }
    }

    fun start(cleanUp: Defer) {
        remoteHost.start(scheduler!!, cleanUp)
    }

    /** Connects to the other instances: once this one answers, so that each can reach its own address too. */
    fun startCluster() {
        cluster?.mesh?.start(peers)
    }
}
