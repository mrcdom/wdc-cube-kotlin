package br.com.wdc.store.backend

import br.com.wdc.framework.api.security.CryptoProvider
import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.auth.JwtSecretRule
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.concurrent.ThreadScheduledExecutor
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.framework.cube.remote.RemoteHosting
import br.com.wdc.framework.api.server.ApiTasks
import br.com.wdc.store.backend.cluster.ClusterKey
import br.com.wdc.store.backend.cluster.ClusterMesh
import br.com.wdc.store.backend.cluster.StoreCluster
import br.com.wdc.store.backend.observability.Observability
import br.com.wdc.store.backend.supports.SqlDataSourceSupport
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.config.AppConfig
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.persistence.StoreRepositoryBootstrap
import br.com.wdc.framework.auth.AuthenticationServiceImpl
import br.com.wdc.store.scripts.sgbd.DBCreate
import br.com.wdc.store.view.remote.RemoteStoreApplication
import br.com.wdc.store.view.remote.RemoteUserSessions

/**
 * @param config the service configuration, already loaded from the work directory
 */
class BusinessContext(private val config: AppConfig) {

    companion object {
        private val LOG = Log.getLogger("BusinessContext")
    }

    private val cleanUp = Defer()

    /** The other instances to tell what they must know (`cluster.peers`); `null` without them. */
    var cluster: StoreCluster? = null
        private set

    /** The metrics and health checks; set by [start]. */
    lateinit var observability: Observability
        private set

    /**
     * The remote view's sessions; set by [start]. Their ids and addresses are signed with a key every instance of this
     * configuration shares, derived from the JWT secret ([RemoteSigningKey]).
     */
    lateinit var remoteApps: RemoteApplicationRegistry
        private set

    /** The server's scheduler, set by [start]: the background work runs on it. */
    private lateinit var scheduler: ThreadScheduledExecutor

    /**
     * The tasks of the actions that report how far they got, asked over REST with `Prefer: respond-async`; set by
     * [start]. Those done are dropped on the [scheduler] once their time is up.
     */
    lateinit var apiTasks: ApiTasks
        private set

    /** The remote sessions' background work, from [startRemoteViews] to [stopRemoteViews]. */
    private var remoteViews: AutoCloseable? = null

    /**
     * Starts the remote sessions' background work: what changes in a session off a message goes out, and the sessions
     * whose client went away are released.
     */
    fun startRemoteViews() {
        if (remoteViews == null) remoteViews = remoteApps.start(scheduler)
    }

    fun stopRemoteViews() {
        remoteViews?.close()
        remoteViews = null
    }

    /** What makes and releases the remote view's sessions ([remoteApps] is its registry); set by [start]. */
    private lateinit var remoteHosting: RemoteHosting<RemoteStoreApplication>

    /** The addresses of `cluster.peers`, connected to once the server is up ([startCluster]). */
    private val peers: List<String> = config.getList("cluster.peers")

    fun stop() {
        cluster = null
        cleanUp.run()
        ScheduledExecutor.BEAN.set(null)
        CryptoProvider.BEAN.set(null)
    }

    fun start() {
        requireSecret()
        try {
            CryptoProvider.BEAN.set(JceCryptoProvider())

            // one scheduler for the server's background work, handed to each part, and the presenters' timers'
            val scheduler = ThreadScheduledExecutor.ofVirtualThreads("background")
            cleanUp.push { scheduler.close() }
            this.scheduler = scheduler
            ScheduledExecutor.BEAN.set(scheduler)

            val dataSourceSupport = SqlDataSourceSupport(config, StoreConfig.dataDir)
            val dataSource = dataSourceSupport.init(cleanUp)

            dataSource.connection.use { connection ->
                val command = DBCreate().withConnection(connection)
                if (config.getBoolean("database.reset", false)) {
                    command.withReset()
                }
                command.run()
            }

            StoreRepositoryBootstrap.initialize(dataSource, dataSourceSupport.logSql, dataSourceSupport.dialect, cleanUp)

            // set, or the work directory's own ([requireSecret]): security is always on
            val jwtSecret = checkNotNull(StoreConfig.jwtSecret) { "security.jwt.secret was neither set nor read" }
            remoteHosting = RemoteStoreApplication.hosting(RemoteAppSecurity(RemoteSigningKey.from(jwtSecret)))
                .withLimits(config.getInt("server.maxSessions", -1), config.getInt("server.sessionTtlSeconds", -1))
                // one client address fills its own share of the sessions, not the host
                .withAddressLimits(
                    config.getInt("server.sessionsPerAddress", 50),
                    config.getInt("server.sessionInitsPerMinute", 60),
                )
            remoteApps = remoteHosting.registry()

            // first, so that what the rest counts from its start reaches /metrics
            observability = Observability(
                token = config.get("management.token")?.takeIf { it.isNotBlank() },
                dataSource = dataSource,
                remoteApps = remoteApps,
                cluster = { cluster },
            )
            observability.start(cleanUp)

            val cluster = createCluster(jwtSecret)
            StoreRepositoryBootstrap.initializeSecurity(
                jwtSecret = jwtSecret,
                scheduler = scheduler,
                refreshTokenTtlDays = StoreConfig.refreshTokenTtlDays,
                cleanUp = cleanUp,
                events = cluster?.sessionEvents,
            )
            (AuthenticationService.BEAN.getOrNull() as? AuthenticationServiceImpl)?.let { auth ->
                // a remote view is signed in as its user with no token to refuse: it is signed out when the
                // user's sessions are ended, on this instance or on another
                val remoteUsers = RemoteUserSessions(remoteHosting).follow(auth)
                cleanUp.push { remoteUsers.close() }
            }

            // an action that reports runs as a task for a client that prefers one. Made last, so that it closes first:
            // its tasks are cancelled and waited for while the data source, the repositories, the authentication
            // and the scheduler they run on are still there
            val apiTasks = ApiTasks(scheduler)
            cleanUp.push { apiTasks.close() }
            this.apiTasks = apiTasks

            LOG.info("WDC Store backend context initialized with database {}", dataSourceSupport.jdbcUrl)
        } catch (e: Exception) {
            throw IllegalStateException("Failed to initialize the store backend context", e)
        }
    }

    /**
     * The key everything the backend proves hangs on: `security.jwt.secret`, which has to be a secret
     * ([JwtSecretRule], the framework's sign-in's) — too short, or the example's text, and the backend does not start:
     * checked here before the mesh's keys are derived from it, and again by the sign-in's settings.
     *
     * Without it, the backend uses the key of its work directory, `config/jwt.secret` ([JwtSecretFile.ofWorkDirectory]),
     * made and written there on the first start without one: the sessions outlive a restart, and there is one way to
     * run, always secure. A key of one work directory is no other instance's, so `cluster.peers` needs the secret set.
     */
    internal fun requireSecret() {
        val jwtSecret = StoreConfig.jwtSecret
        if (!jwtSecret.isNullOrBlank()) {
            JwtSecretRule.require(jwtSecret)
            return
        }
        check(peers.isEmpty()) {
            "cluster.peers needs security.jwt.secret, the same on every instance: the instances prove to each other a " +
                "key derived from it"
        }
        val configDir = checkNotNull(StoreConfig.configDir) { "Work directory not given" }
        val (secret, made) = JwtSecretFile.ofWorkDirectory(configDir)
        StoreConfig.Internals.setJwtSecret(secret)
        if (made) {
            LOG.warn("No security.jwt.secret: a new key was made and written to {}, which signs the sessions from now on", configDir.resolve(JwtSecretFile.FILE_NAME))
        } else {
            LOG.info("No security.jwt.secret: the sessions are signed with the work directory's key ({})", configDir.resolve(JwtSecretFile.FILE_NAME))
        }
    }

    /**
     * The mesh to the other instances, when `cluster.peers` names them. Their proof of being one of them is a key
     * derived from the JWT secret, so the mesh needs it.
     */
    private fun createCluster(jwtSecret: String): StoreCluster? {
        if (peers.isEmpty()) return null
        val mesh = ClusterMesh(ClusterKey.from(jwtSecret))
        cleanUp.push { mesh.close() }
        val cluster = StoreCluster(mesh)
        val images = cluster.shareImageChanges()
        cleanUp.push { images.close() }
        val remoteSessions = cluster.shareRemoteSessions(remoteApps)
        cleanUp.push { remoteSessions.close() }
        this.cluster = cluster
        return cluster
    }

    /** Connects to the other instances: once this one is up, so that their connections to it find it. */
    fun startCluster() {
        cluster?.mesh?.start(peers)
    }
}
