package br.com.wdc.store.persistence.security

import br.com.wdc.framework.auth.SessionEvents
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.store.persistence.StoreDSLContext
import org.postgresql.PGConnection
import java.sql.Connection
import javax.sql.DataSource

/**
 * [SessionEvents] over PostgreSQL's `LISTEN`/`NOTIFY`, on the database every instance shares.
 *
 * Ending a session sends `pg_notify(CHANNEL, sessionId)` through the store's connection — inside a transaction, it goes
 * when the transaction commits; ending a user's sessions sends `pg_notify(USER_CHANNEL, userId)` once that change has committed. Each
 * instance listens to both on a connection of its own, from a thread of its own ([start]), and tells its session
 * cache and whoever follows the users. When that connection is lost, the notices sent meanwhile are lost with it:
 * after reconnecting, the cache is told to trust nothing it kept ([SessionEvents.listen]'s `onMissed`), and reads the
 * sessions from the database again.
 */
class PostgresSessionEvents(private val dataSource: DataSource) : SessionEvents, AutoCloseable {

    companion object {
        private val LOG = Log.getLogger("PostgresSessionEvents")

        /** The channel the instances talk on. */
        const val CHANNEL = "wdc_store_session_ended"

        /** The channel of the users whose sessions were ended: the payload is the user's id. */
        const val USER_CHANNEL = "wdc_store_user_sessions_ended"

        private const val POLL_MILLIS = 500
        /** How often the listening connection is asked something, to find out it died without telling. */
        private const val ALIVE_CHECK_NANOS = 15_000_000_000L
        private const val ALIVE_TIMEOUT_SECONDS = 5
        private const val RETRY_MILLIS = 2_000L
    }

    @Volatile
    private var onEnded: (String) -> Unit = {}

    @Volatile
    private var onUserEnded: (Long) -> Unit = {}

    @Volatile
    private var onMissed: () -> Unit = {}

    @Volatile
    private var running = false
    private var thread: Thread? = null

    override fun sessionEnded(sessionId: String) {
        StoreDSLContext.BEAN.get().execute("select pg_notify(?, ?)", CHANNEL, sessionId)
    }

    override fun userSessionsEnded(userId: Long) {
        StoreDSLContext.BEAN.get().execute("select pg_notify(?, ?)", USER_CHANNEL, userId.toString())
    }

    override fun listen(onEnded: (sessionId: String) -> Unit, onUserEnded: (userId: Long) -> Unit, onMissed: () -> Unit) {
        this.onEnded = onEnded
        this.onUserEnded = onUserEnded
        this.onMissed = onMissed
    }

    /** Starts listening, in a thread of its own; [close] stops it. */
    fun start(): PostgresSessionEvents {
        running = true
        thread = Thread.ofVirtual().name("session-events").start { listenLoop() }
        return this
    }

    override fun close() {
        running = false
        thread?.interrupt()
        thread?.join(2_000)
    }

    private fun listenLoop() {
        var connectedBefore = false
        var failedBefore = false
        while (running) {
            try {
                dataSource.connection.use { connection ->
                    connection.autoCommit = true
                    connection.createStatement().use {
                        it.execute("LISTEN $CHANNEL")
                        it.execute("LISTEN $USER_CHANNEL")
                    }
                    // a reconnection may have missed notices, and so may a first connection that took more than
                    // one try (the instance was already serving): nothing kept in memory can be trusted
                    if (connectedBefore || failedBefore) onMissed()
                    connectedBefore = true
                    poll(connection)
                }
            } catch (e: Exception) {
                if (!running) return
                failedBefore = true
                LOG.warn("Listening to session events failed ({}); retrying", e.message)
                try {
                    Thread.sleep(RETRY_MILLIS)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    private fun poll(connection: Connection) {
        val pg = connection.unwrap(PGConnection::class.java)
        var checkedAt = System.nanoTime()
        while (running) {
            val notifications = pg.getNotifications(POLL_MILLIS)
            for (notification in notifications.orEmpty()) {
                when (notification.name) {
                    CHANNEL -> onEnded(notification.parameter)
                    USER_CHANNEL -> notification.parameter.toLongOrNull()?.let { onUserEnded(it) }
                }
            }
            // A connection dropped without a word (an idle timeout on the way, a failover behind a proxy) gives no
            // notices and no error: asked something now and then, it fails, and the loop connects again and tells
            // the cache it may have missed notices.
            if (System.nanoTime() - checkedAt >= ALIVE_CHECK_NANOS) {
                connection.createStatement().use { statement ->
                    statement.queryTimeout = ALIVE_TIMEOUT_SECONDS
                    statement.execute("SELECT 1")
                }
                checkedAt = System.nanoTime()
            }
        }
    }
}
