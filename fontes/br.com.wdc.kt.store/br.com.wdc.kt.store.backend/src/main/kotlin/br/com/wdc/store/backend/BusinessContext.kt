package br.com.wdc.store.backend

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.persistence.transaction.RemoteTransactionCoordinatorImpl
import br.com.wdc.framework.persistence.transaction.RemoteTransactionOptions
import br.com.wdc.store.backend.cluster.ClusterKey
import br.com.wdc.store.backend.cluster.ClusterMesh
import br.com.wdc.store.backend.cluster.StoreCluster
import br.com.wdc.store.backend.observability.Observability
import br.com.wdc.store.backend.supports.SqlDataSourceSupport
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.config.AppConfig
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.domain.security.CryptoProvider
import br.com.wdc.store.domain.security.JceCryptoProvider
import br.com.wdc.store.persistence.StoreRepositoryBootstrap
import br.com.wdc.store.persistence.concurrent.ScheduledExecutorAdapter
import br.com.wdc.store.persistence.rest.RemoteTransactions
import br.com.wdc.store.persistence.security.AuthenticationServiceImpl
import br.com.wdc.store.scripts.sgbd.DBCreate
import br.com.wdc.store.view.remote.RemoteRootPresenter
import br.com.wdc.store.view.remote.RemoteUserSessions
import br.com.wdc.store.view.remote.VirtualThreadFactory
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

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
     * `true` when no `security.jwt.secret` was set and the run is a local one (`security.insecure = true`): the key that
     * signs the sessions was made at startup ([requireSecurityOrInsecure]).
     */
    var keyMadeAtStartup: Boolean = false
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
        requireSecurityOrInsecure()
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

            // first, so that what the rest counts from its start reaches /metrics
            observability = Observability(
                token = config.get("management.token")?.takeIf { it.isNotBlank() },
                dataSource = dataSource,
                remoteApps = RemoteRootPresenter.REGISTRY,
                transactions = { RemoteTransactions.COORDINATOR.getOrNull() },
                cluster = { cluster },
            )
            observability.start(cleanUp)

            // the transactions the REST clients open and close on their own
            val coordinator = RemoteTransactionCoordinatorImpl({ dataSource }, RemoteTransactionOptions.fromConfig("", config::getInt))
            RemoteTransactions.COORDINATOR.set(coordinator)
            cleanUp.push { RemoteTransactions.COORDINATOR.set(null) }
            // rolls back abandoned transactions even when no one opens a new one
            val reaper = coordinator.startReaper(scheduledExecutor)
            cleanUp.push { reaper.close() }
            // releases the remote React applications whose client went away
            val remoteApps = RemoteRootPresenter.REGISTRY.startCleanup(scheduledExecutor)
            cleanUp.push { remoteApps.close() }

            // set, or made at startup for a local run ([requireSecurityOrInsecure]): security is always on
            val jwtSecret = checkNotNull(StoreConfig.jwtSecret) { "security.jwt.secret was neither set nor made" }
            val cluster = createCluster(jwtSecret)
            // the remote view's session ids are signed with a key every instance of this configuration shares
            RemoteAppSecurity.useKey(RemoteSigningKey.from(jwtSecret))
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
                val remoteUsers = RemoteUserSessions().follow(auth)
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
     * Without it the backend starts only when `security.insecure = true` says it is a local run, and then makes a key
     * of its own ([JwtSecretRule.generate]): the sign-in, the tokens and the actions work as with a secret, but a
     * restart signs everyone out (the tokens and the stored sessions were the old key's), and no other instance can
     * share the key — so `cluster.peers` is refused.
     */
    internal fun requireSecurityOrInsecure() {
        val jwtSecret = StoreConfig.jwtSecret
        if (!jwtSecret.isNullOrBlank()) {
            JwtSecretRule.require(jwtSecret)
            return
        }
        check(config.getBoolean("security.insecure", false)) {
            "security.jwt.secret is not set: the sessions would have no key to sign them with. " +
                "Set it, or set security.insecure = true for a local run only"
        }
        check(peers.isEmpty()) {
            "cluster.peers needs security.jwt.secret: the instances prove to each other a key derived from it"
        }
        StoreConfig.Internals.setJwtSecret(JwtSecretRule.generate())
        keyMadeAtStartup = true
        LOG.warn(
            "security.insecure: no security.jwt.secret, so a key made at startup signs the sessions; " +
                "a restart signs everyone out, and this instance is the only one",
        )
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
        val remoteSessions = cluster.shareRemoteSessions(RemoteRootPresenter.REGISTRY)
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
