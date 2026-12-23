package br.com.wdc.store.backend

import br.com.wdc.framework.api.security.CryptoProvider
import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.store.backend.cluster.ClusterKey
import br.com.wdc.store.backend.cluster.ClusterMesh
import br.com.wdc.store.backend.cluster.StoreCluster
import br.com.wdc.store.backend.observability.Observability
import br.com.wdc.store.backend.supports.SqlDataSourceSupport
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.config.AppConfig
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.persistence.StoreRepositoryBootstrap
import br.com.wdc.store.persistence.concurrent.ScheduledExecutorAdapter
import br.com.wdc.store.persistence.security.AuthenticationServiceImpl
import br.com.wdc.store.scripts.sgbd.DBCreate
import br.com.wdc.store.view.remote.RemoteStoreApplication
import br.com.wdc.store.view.remote.RemoteUserSessions
import br.com.wdc.store.view.remote.VirtualThreadFactory
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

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

            val scheduledExecutor = createScheduledExecutor()
            ScheduledExecutor.BEAN.set(ScheduledExecutorAdapter(scheduledExecutor))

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
            val maxSessions = config.getInt("server.maxSessions", RemoteApplicationRegistry.UNLIMITED)
            if (maxSessions >= 1) LOG.info("Remote sessions limited to {} at once", maxSessions)
            remoteApps = RemoteStoreApplication.registry(RemoteAppSecurity(RemoteSigningKey.from(jwtSecret)), maxSessions)
            val sessionTtlSeconds = config.getInt("server.sessionTtlSeconds", -1)
            if (sessionTtlSeconds == 0) {
                remoteApps.sessionLifeSpan = Duration.ZERO
                LOG.info("Remote sessions released as their socket closes")
            } else if (sessionTtlSeconds > 0) {
                remoteApps.sessionLifeSpan = sessionTtlSeconds.seconds
                LOG.info("Remote sessions kept {} s without their socket", sessionTtlSeconds)
            }

            // first, so that what the rest counts from its start reaches /metrics
            observability = Observability(
                token = config.get("management.token")?.takeIf { it.isNotBlank() },
                dataSource = dataSource,
                remoteApps = remoteApps,
                cluster = { cluster },
            )
            observability.start(cleanUp)

            // releases the remote React applications whose client went away
            val remoteCleanup = remoteApps.startCleanup(scheduledExecutor)
            cleanUp.push { remoteCleanup.close() }

            val cluster = createCluster(jwtSecret)
            StoreRepositoryBootstrap.initializeSecurity(
                jwtSecret = jwtSecret,
                refreshTokenTtlDays = StoreConfig.refreshTokenTtlDays,
                cleanUp = cleanUp,
                events = cluster?.sessionEvents,
            )
            // drops the expired sessions and the unanswered login challenges, even when no one signs in
            (AuthenticationService.BEAN.getOrNull() as? AuthenticationServiceImpl)?.let { auth ->
                val cleanup = auth.startCleanup(scheduledExecutor)
                cleanUp.push { cleanup.close() }
                // a remote view is signed in as its user with no token to refuse: it is signed out when the
                // user's sessions are ended, on this instance or on another
                val remoteUsers = RemoteUserSessions(remoteApps).follow(auth)
                cleanUp.push { remoteUsers.close() }
            }

            LOG.info("WDC Store backend context initialized with database {}", dataSourceSupport.jdbcUrl)
        } catch (e: Exception) {
            throw IllegalStateException("Failed to initialize the store backend context", e)
        }
    }

    /**
     * The key everything the backend proves hangs on: `security.jwt.secret`, which has to be a secret
     * ([JwtSecretRule]) — too short, or the example's text, and the backend does not start.
     *
     * Without it, the backend uses the key of its work directory, `config/jwt.secret` ([JwtSecretRule.ofWorkDirectory]),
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
        val (secret, made) = JwtSecretRule.ofWorkDirectory(configDir)
        StoreConfig.Internals.setJwtSecret(secret)
        if (made) {
            LOG.warn("No security.jwt.secret: a new key was made and written to {}, which signs the sessions from now on", configDir.resolve(JwtSecretRule.FILE_NAME))
        } else {
            LOG.info("No security.jwt.secret: the sessions are signed with the work directory's key ({})", configDir.resolve(JwtSecretRule.FILE_NAME))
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

    private fun createScheduledExecutor(): ScheduledExecutorService {
        return Executors.newScheduledThreadPool(1, VirtualThreadFactory.ofVirtual("ScheduledTasks"))
    }
}
