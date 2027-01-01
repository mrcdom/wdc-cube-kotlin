package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.concurrent.PerMinuteLimit
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.function.Registration
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.util.Defer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The remote sessions alive, by id: has each one made with [make] on the client's first message, and, once started
 * on a scheduler ([init]), releases the ones past their life and sends what changed in a session outside a client message, or
 * while its events run. An application's [RemoteHosting] makes its registry, and its sessions.
 *
 * @param make makes and starts the application of a new session, given its id and the client's first message
 */
class RemoteApplicationRegistry(
    /** The host's signatures: the ids it hands out ([newSessionId]) and checks, and each session's addresses. */
    val security: RemoteAppSecurity,
    private val make: (id: String, request: Map<String, Any?>) -> RemoteApplication,
) {

    /**
     * The most sessions alive at once ([UNLIMITED], or any number below 1, for no limit). Past it the host makes no
     * session ([CapacityExceededException]), and hands out no id ([isFull]). Set it before the host takes sessions
     * ([RemoteHosting.withLimits]).
     */
    @Volatile
    var maxSessions: Int = UNLIMITED

    /**
     * The most sessions alive at once of one client address, as the host resolves it ([UNLIMITED], or any number
     * below 1, for no limit): one more is refused to that address alone ([CapacityExceededException]), as a host at
     * capacity, and every other client goes on. Set it high enough for the clients that share one address (an office
     * behind its NAT), before the host takes sessions ([RemoteHosting.withAddressLimits]).
     */
    @Volatile
    var sessionsPerAddress: Int = UNLIMITED

    /**
     * The most session ids one client address takes per minute ([UNLIMITED], or any number below 1, for no limit):
     * [admitSessionInit] counts them.
     */
    @Volatile
    var sessionInitsPerMinute: Int = UNLIMITED

    private val sessionInits = PerMinuteLimit({ sessionInitsPerMinute })

    /**
     * Counts a session id that [address] asks for: `0` when it may take one, or else the seconds it waits
     * ([sessionInitsPerMinute]). An unknown address (`null`) is not counted.
     */
    fun admitSessionInit(address: String?): Long = sessionInits.count(address)

    companion object {
        private val LOG = Log.getLogger("RemoteApplicationRegistry")

        /**
         * Where the client is, by its first message: the browser's start event's `p.path`, or else the handshake's
         * `path` — a client that reconnects to a session this host no longer has (released, or made on another
         * instance) sends only the handshake, and must not lose its place. Only a signed address is followed.
         */
        internal fun initialPath(request: Map<String, Any?>): String? {
            @Suppress("UNCHECKED_CAST")
            val form = request[RemoteBrowserPresenter.BROWSER_VSID] as? Map<String, Any?>
            return (form?.get("p.path") as? String)?.takeIf { it.isNotBlank() }
                ?: (request["path"] as? String)?.takeIf { it.isNotBlank() }
        }

        /** How often the changes made outside a client message go out. */
        const val FLUSH_INTERVAL_MS = 50L

        /**
         * The least time between two flushes of a session made at once ([flushSoon]): an action that changes its scope
         * in a loop sends one message per frame, not one per change. What comes sooner goes with the next sweep.
         */
        internal val FLUSH_SOON_GAP_NANOS = TimeUnit.MILLISECONDS.toNanos(16)

        /** No limit to the sessions alive at once ([maxSessions]). */
        const val UNLIMITED = -1
    }

    /**
     * How long a session whose application outlives its connection ([RemoteApplication.keepsSessionWithoutConnection])
     * lives without a message and without an open socket; [RemoteApplicationSupport.DEFAULT_LIFE_SPAN] unless set.
     * Zero: no session outlives its connection, and each waits for its client only
     * [RemoteApplicationSupport.GRACE_AFTER_DROP] once its socket closed. Set it before the host takes sessions: a
     * session keeps the life span it was made with.
     */
    @Volatile
    var sessionLifeSpan: Duration = RemoteApplicationSupport.DEFAULT_LIFE_SPAN
        set(value) {
            require(!value.isNegative()) { "A session's life span is zero or more: $value" }
            field = value
        }

    /** Whether no session outlives its connection ([sessionLifeSpan] zero). */
    val isImmediateRelease: Boolean get() = sessionLifeSpan == Duration.ZERO

    /** Whether [app]'s session outlives its connection: the application's say, unless no session does here. */
    internal fun keepsWithoutConnection(app: RemoteApplication): Boolean =
        !isImmediateRelease && app.keepsSessionWithoutConnection()

    private val apps = ConcurrentHashMap<String, RemoteApplication>()

    private val dirty = ConcurrentHashMap<String, RemoteApplicationSupport>()

    /** The start in force: from [init] until its clean-up runs. */
    @Volatile
    private var work: Work? = null

    private val createdListeners = CopyOnWriteArrayList<(id: String) -> Unit>()

    private val messageListeners = CopyOnWriteArrayList<(nanos: Long, failed: Boolean) -> Unit>()

    fun get(id: String?): RemoteApplication? = if (id.isNullOrBlank()) null else apps[id]

    val activeSessionCount: Int get() = apps.size

    /**
     * The applications of the sessions alive now, for what the host has to ask of each one — to sign out the ones of a
     * user whose access ended, for example. A snapshot: a session made or released meanwhile may be missing or still
     * in it. What is asked of an application runs as an action of its own, never from the caller's thread.
     */
    fun applications(): List<RemoteApplication> = ArrayList(apps.values)

    /**
     * The session [id], made from the first message after its client's handshake ([request], which [RemoteDispatcher]
     * gives the handshake's `path`) for a client at [address] when it is not here: the application goes where the
     * client is ([initialPath]) with that message, which brings what the client kept in its storage. A host with its
     * most sessions alive makes no more, and neither does an address with its own share ([sessionsPerAddress]): both
     * refuse with [CapacityExceededException]. An unknown address (`null`) has no share of its own.
     */
    fun getOrCreate(id: String, request: Map<String, Any?>, address: String? = null): RemoteApplication {
        apps[id]?.let { return it }
        var created = false
        val perAddress = if (address == null) UNLIMITED else sessionsPerAddress
        val app = if (maxSessions < 1 && perAddress < 1) {
            apps.computeIfAbsent(id) { create(id, request).also { created = true } }
        } else {
            // one at a time: two made at once would both find a place left, and pass the limit
            synchronized(creating) {
                apps[id] ?: run {
                    if (isFull) throw CapacityExceededException(maxSessions)
                    if (perAddress > 0 && aliveAt(address!!) >= perAddress) {
                        throw CapacityExceededException.perAddress(address, perAddress)
                    }
                    // counted from here, in the same step as the check: the next one from that address sees it
                    apps.computeIfAbsent(id) {
                        create(id, request).also { it.remote.madeFor = address; created = true }
                    }
                }
            }
        }
        if (created) tellCreated(id)
        return app
    }

    /** The sessions alive now that were made for a client at [address]. */
    private fun aliveAt(address: String): Int =
        apps.values.count { !it.remote.isReleased && it.remote.madeFor == address }

    /** Whether the host has its most sessions alive ([maxSessions]): it makes no more, and hands out no id. */
    val isFull: Boolean get() = maxSessions >= 1 && apps.size >= maxSessions

    private val creating = Any()

    private fun tellCreated(id: String) {
        for (listener in createdListeners) {
            try {
                listener(id)
            } catch (e: Exception) {
                LOG.error("Telling that session {} is here", RemoteAppSecurity.logName(id), e)
            }
        }
    }

    /**
     * Calls [listener] with the id of each session made here ([getOrCreate]), and of each one whose client connected
     * to it again ([arrived]). With several instances, a session made
     * here under an id another instance knows means the client moved here: that one can let go of its own
     * ([releaseIdle]). Removing the result ([Registration.remove]) stops it.
     */
    fun onCreated(listener: (id: String) -> Unit): Registration {
        createdListeners += listener
        return Registration { createdListeners -= listener }
    }

    private fun create(id: String, request: Map<String, Any?>): RemoteApplication {
        val app = make(id, request)
        // from now on, changes outside a message are flushed
        app.remote.registry = this
        return app
    }

    // :: Life

    /**
     * Releases the applications past their life with no open socket; one with an open socket gets more life. A socket
     * that closed counts as none, whether or not its close was told to the session. Runs on a periodic task: whatever
     * one session throws is logged and the sweep goes on — a periodic task that throws is never run again, and no
     * session would expire after it.
     */
    fun removeExpireds(now: Long = System.currentTimeMillis()) {
        for (app in apps.values) {
            val session = app.remote
            try {
                if (!session.isExpired(now)) continue
                // its life was cut when its socket closed, and it came to outlive its connection since (a sign-in that
                // ended after the drop): it gets the whole life of one that does
                if (session.waitsAfterDrop && keepsWithoutConnection(app)) {
                    session.extendLife()
                    continue
                }
                if (!releaseIfIdle(app) && session.wsSession != null) session.extendLife()
            } catch (e: Throwable) {
                LOG.error("Expiry error for app {}", RemoteAppSecurity.logName(session.id), e)
            }
        }
    }

    // :: Messages

    /**
     * Calls [listener] after each client message the transport handled, with how long it took and whether it failed
     * (not carried out: unreadable, refused, no room for its session, or an error while answering): for metrics. Removing the result ([Registration.remove]) stops it.
     */
    fun onMessage(listener: (nanos: Long, failed: Boolean) -> Unit): Registration {
        messageListeners += listener
        return Registration { messageListeners -= listener }
    }

    /** Told by the transport ([onMessage]): a client message took [nanos] to handle. */
    fun messageHandled(nanos: Long, failed: Boolean) {
        for (listener in messageListeners) {
            try {
                listener(nanos, failed)
            } catch (e: Exception) {
                LOG.error("Telling a message was handled", e)
            }
        }
    }

    /**
     * Releases the session [id] if it is here and has no socket: its client went on elsewhere. One with a socket is
     * kept — its client is still here. `true` if it was released.
     */
    fun releaseIdle(id: String): Boolean {
        val app = apps[id] ?: return false
        return releaseIfIdle(app)
    }

    /**
     * Releases [app] if no connection holds its session — in one step with a connection attaching
     * ([RemoteApplicationSupport.claimIfIdle]), so neither a delayed notice, nor the cleanup, nor the close of an old
     * socket takes the session from under a reconnection. The session leaves the registry at once: a client that
     * comes while it is being released finds none, and gets a new one. `true` if it was released.
     */
    fun releaseIfIdle(app: RemoteApplication): Boolean {
        val session = app.remote
        if (!session.claimIfIdle()) return false
        apps.remove(session.id, app)
        try {
            app.release()
        } catch (e: Exception) {
            LOG.error("Releasing session {}", RemoteAppSecurity.logName(session.id), e)
        } finally {
            dirty.remove(session.id, session)
        }
        return true
    }

    /**
     * The client of session [id], which this host already had, connected to it again: told to the same listeners as a
     * session made here ([onCreated]) — with several instances, the others let go of their copy.
     */
    fun arrived(id: String) {
        if (apps.containsKey(id)) tellCreated(id)
    }

    /**
     * [app], let go of while a connection was coming ([RemoteApplicationSupport.claimIfIdle]) and not out of the
     * registry yet: it leaves now, and the connection makes the session anew.
     */
    internal fun forgetClaimed(app: RemoteApplication) {
        apps.remove(app.remote.id, app)
    }

    /** The session was released ([RemoteApplicationSupport.release]). */
    internal fun forget(session: RemoteApplicationSupport) {
        dirty.remove(session.id, session)
        val app = apps[session.id]
        if (app != null && app.remote === session) apps.remove(session.id, app)
    }

    // :: Flush

    /**
     * Starts the registry's background work on [scheduler]: every [FLUSH_INTERVAL_MS] it sends what changed in the
     * sessions outside a client message, or while its events run, and every [expiryInterval] it releases the
     * applications past their life ([removeExpireds]); without it, a screen would draw only what its last answer
     * carried, and an application whose client went away would stay in memory for good. [cleanUp] stops both and
     * empties the queue of the sessions waiting for a flush, and a start after it starts again. A start that fails
     * halfway undoes what it scheduled and leaves the registry not started; the clean-up of a start stops only that
     * start, never a later one.
     *
     * @throws IllegalStateException when it is started already: a second start would leave the first's work running
     *   on a scheduler the caller may stop
     * @throws IllegalArgumentException when [expiryInterval] is not positive
     */
    @Synchronized
    fun init(scheduler: ScheduledExecutor, cleanUp: Defer, expiryInterval: Duration = 30.seconds) {
        require(expiryInterval.inWholeMilliseconds > 0) { "The expiry interval must be positive: $expiryInterval" }
        check(this.work == null) { "The remote registry is started already" }
        val expiring = scheduler.scheduleAtFixedRate({ removeExpireds() }, expiryInterval, expiryInterval)
        val sweeping = try {
            scheduler.scheduleAtFixedRate(::sweep, FLUSH_INTERVAL_MS.milliseconds, FLUSH_INTERVAL_MS.milliseconds)
        } catch (e: Throwable) {
            expiring.remove()
            throw e
        }
        val work = Work(scheduler, sweeping, expiring)
        this.work = work
        cleanUp.push { stop(work) }
        LOG.info("RemoteApplicationRegistry initialized")
    }

    /**
     * What runs the background work, once [init] started it.
     *
     * @throws IllegalStateException when the registry is not started
     */
    fun scheduler(): ScheduledExecutor =
        work?.scheduler ?: throw IllegalStateException("the registry is not started: init(scheduler, cleanUp) starts it")

    /** One start: its scheduler and its two tasks. A start's clean-up stops that start only. */
    private class Work(val scheduler: ScheduledExecutor, val sweeping: Registration, val expiring: Registration)

    @Synchronized
    private fun stop(started: Work) {
        if (work !== started) return
        started.sweeping.remove()
        started.expiring.remove()
        work = null
        // what waited for a flush goes with the start that would have made it: a later start flushes what changes
        // after it, each session queued again by its next change
        dirty.clear()
        LOG.info("RemoteApplicationRegistry stopped")
    }

    internal fun enqueueDirty(session: RemoteApplicationSupport) {
        dirty[session.id] = session
    }

    /**
     * Flushes each session marked. A mark is taken one by one, right before its session is flushed: one made at any
     * moment — while the others are flushed, or while its own session is — either goes in this sweep or stays for the
     * next, and none is lost.
     */
    internal fun sweep() {
        for (session in ArrayList(dirty.values)) flushMarked(session)
    }

    /**
     * Flushes [session] now, off the sweep, while a client message's events run: what an
     * action changes reaches the user while it is still running, not up to [FLUSH_INTERVAL_MS] later. At most one per
     * [FLUSH_SOON_GAP_NANOS]; what comes sooner, or while the registry does not flush, goes with the sweep. The mark
     * is taken as the sweep takes it, so one flush or the other sends what changed, and neither twice.
     */
    internal fun flushSoon(session: RemoteApplicationSupport) {
        val executor = work?.scheduler ?: return
        val now = System.nanoTime()
        if (now - session.lastFlushSoonNanos < FLUSH_SOON_GAP_NANOS) return
        session.lastFlushSoonNanos = now
        try {
            executor.execute { flushMarked(session) }
        } catch (_: RejectedExecutionException) {
            // the registry stopped flushing meanwhile
        }
    }

    private fun flushMarked(session: RemoteApplicationSupport) {
        if (!dirty.remove(session.id, session)) return
        try {
            session.flushDirtyViews()
        } catch (e: java.io.IOException) {
            // its client went away under the flush: routine, and the next connection gets every view
            LOG.debug("Flushing session {}: {}", RemoteAppSecurity.logName(session.id), e.message)
        } catch (e: Exception) {
            LOG.error("Flushing session {}", RemoteAppSecurity.logName(session.id), e)
        }
    }
}
