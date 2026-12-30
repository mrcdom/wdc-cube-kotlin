package br.com.wdc.framework.auth

import br.com.wdc.framework.commons.log.Log
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * The users' sessions: kept in the database ([SessionStore]), so that any backend instance answers for a session made
 * on another, and held in memory here for speed. A copy in memory is let go of when the session ends here, and when
 * another instance says it ended there ([SessionEvents]).
 *
 * A read that goes to the database runs alongside the ends: one that read a session before it ended must not put it
 * back. Every letting go counts ([dropped]); a read holds what it found only if nothing was let go of meanwhile.
 */
class AccessContextCache(
    settings: AuthSettings,
    /** The time, for the access token's expiry and the refresh token's window; a test passes its own. */
    private val clock: Clock = Clock.systemUTC(),
    /** Told when another instance says it ended the sessions of a user: for what is signed in as the user here, such as a remote view, to check its session at once. */
    private val onUserEndedElsewhere: (userId: Long) -> Unit = {},
    /** Told, after the copies held here are let go of, when notices of the other instances may have been missed. */
    private val onNoticesMissed: () -> Unit = {},
) {

    companion object {
        private val LOG = Log.getLogger("AccessContextCache")
        private val ACCESS_TOKEN_TTL = Duration.ofMinutes(30)
    }

    /** What signs the access tokens. */
    val jwtSecret: String = settings.jwtSecret

    private val refreshTokenTtl: Duration = settings.refreshTokenTtl

    /** How the other instances learn that a session ended here, and this one learns of theirs. */
    private val events: SessionEvents = settings.events

    private val users: AuthUsers = settings.users
    private val meters: AuthMeters = settings.meters
    private val sessionStore = SessionStore(settings.dsl, settings.tables)
    private val bySessionId = ConcurrentHashMap<String, AccessContext>()
    private val refreshTokenIndex = ConcurrentHashMap<String, String>() // refreshToken → sessionId

    /** How many times a copy was let go of: a read from the database holds its result only if this did not change. */
    private val dropped = AtomicLong()

    init {
        // a session ended on another instance stops being accepted here at once; after missed notices, nothing kept
        // in memory is trusted, and the sessions are read from the database again
        events.listen(
            onEnded = ::forget,
            onUserEnded = onUserEndedElsewhere,
            onMissed = {
                forgetAll()
                onNoticesMissed()
            },
        )
    }

    /**
     * Drops [sessionId] from memory only: it ended or changed elsewhere, which already stored it so; its next use
     * reads the database.
     */
    private fun forget(sessionId: String) {
        meters.changedElsewhere()
        drop(sessionId)
    }

    /** Lets go of the copy of [sessionId] held here, if any. Counts for the reads under way ([getBySessionId]). */
    private fun drop(sessionId: String) {
        dropped.incrementAndGet()
        bySessionId.remove(sessionId)?.let { refreshTokenIndex.remove(it.refreshToken, sessionId) }
    }

    private fun hold(ctx: AccessContext) {
        bySessionId[ctx.sessionId] = ctx
        refreshTokenIndex[ctx.refreshToken] = ctx.sessionId
    }

    /** Lets go of this very copy, if it is still the one held. */
    private fun release(ctx: AccessContext) {
        if (bySessionId.remove(ctx.sessionId, ctx)) refreshTokenIndex.remove(ctx.refreshToken, ctx.sessionId)
    }

    /** The sessions held in memory now. */
    val liveSessions: Int get() = bySessionId.size

    private fun forgetAll() {
        dropped.incrementAndGet()
        bySessionId.clear()
        refreshTokenIndex.clear()
        LOG.info("Session cache cleared: notices of ended sessions may have been missed")
    }

    /** A session that started or was renewed here, with the user as read for it last: what its answer greets. */
    internal class Opened(val session: AccessContext, val user: AuthUser)

    /**
     * A session for [user], who just proved who they are, as read for the proof; `null` when the user changed while it
     * was being made — the login, the roles or the password (the sign-in is then to be done again).
     */
    fun createSession(user: AuthUser): AccessContext? = open(user)?.session

    /** [createSession], with the user as read once the session was stored. */
    internal fun open(user: AuthUser): Opened? {
        val sessionId = UUID.randomUUID().toString()
        val refreshToken = UUID.randomUUID().toString()
        val expiresAt = Instant.now(clock).plus(ACCESS_TOKEN_TTL)
        val ctx = AccessContext(sessionId, user.id, user.login, user.roles, expiresAt, refreshToken)

        hold(ctx)
        // a failure from here on (the store, the user's read) ends the session: nobody would hold it
        val now = try {
            sessionStore.save(ctx)
            stillWhatTheUserIs(ctx) { user.sameAs(it) }
        } catch (e: Throwable) {
            try {
                removeBySessionId(sessionId)
            } catch (also: Throwable) {
                e.addSuppressed(also)
            }
            throw e
        } ?: return null

        LOG.info("Session created for user: {} ({}) sessionId={}", user.login, user.id, sessionId)
        return Opened(ctx, now)
    }

    /**
     * The user as stored now, when [same] says [ctx], just stored, still stands on it. The user was read before the
     * session was stored (and making its key takes a while): a change that came in between ended the sessions it
     * found, and this one was not there to be found. It ends here, and the answer is `null`. One read, which the
     * session's answer greets: a change committed after it finds the session and ends it.
     */
    private inline fun stillWhatTheUserIs(ctx: AccessContext, same: (AuthUser) -> Boolean): AuthUser? {
        val current = users.byId(ctx.userId!!)
        if (current != null && same(current)) return current
        removeBySessionId(ctx.sessionId)
        LOG.info("Session of user ({}) ended as it was made: the user changed meanwhile", ctx.userId)
        return null
    }

    /**
     * Renews a session: the same one, with a new refresh token and a new expiry, and the user's roles and login **as
     * stored now** — a renewal does not carry the ones signed in with. `null` if the refresh token is unknown, already spent
     * or past its window, or the user no longer exists (the session then ends).
     */
    fun refresh(refreshToken: String): AccessContext? = renew(refreshToken)?.session

    /** [refresh], with the user as read once the renewal was stored. */
    internal fun renew(refreshToken: String): Opened? {
        // Try in-memory first, fall back to DB
        var sessionId = refreshTokenIndex[refreshToken]
        var existing: AccessContext? = if (sessionId != null) bySessionId[sessionId] else null

        if (existing == null) {
            // Try DB (e.g. after server restart)
            existing = sessionStore.findByRefreshToken(refreshToken)
            if (existing == null) return null
            sessionId = existing.sessionId
        }

        if (existing.refreshToken != refreshToken) {
            refreshTokenIndex.remove(refreshToken)
            return null
        }

        // the refresh token lives refreshTokenTtl past the access token it came with; after that, sign in again
        if (Instant.now(clock).isAfter(existing.expiresAt.plus(refreshTokenTtl))) {
            removeBySessionId(existing.sessionId)
            LOG.info("Refresh token expired for user: {} ({})", existing.userName, existing.userId)
            return null
        }

        // the user as stored now: a deleted user renews nothing
        val (userName, roles) = users.byId(existing.userId!!)?.let { it.login to it.roles } ?: run {
            removeBySessionId(existing.sessionId)
            LOG.info("Session of a user that no longer exists ended: ({})", existing.userId)
            return null
        }

        // the same session, with a new refresh token: one UPDATE spends the old token and stores the renewal, so the
        // database decides who renews when two calls with the same token arrive together, here or on two instances;
        // the loser gets nothing (as with a token already spent). Calls under way with the access token keep working
        val newRefreshToken = UUID.randomUUID().toString()
        val expiresAt = Instant.now(clock).plus(ACCESS_TOKEN_TTL)
        val ctx = AccessContext(sessionId!!, existing.userId, userName, roles, expiresAt, newRefreshToken)
        val renewed = sessionStore.renew(ctx, refreshToken)
        drop(sessionId)
        refreshTokenIndex.remove(refreshToken)
        if (!renewed) {
            LOG.info("Refresh token already spent for user: {} ({})", existing.userName, existing.userId)
            return null
        }
        // the copies held on the other instances are not the stored session any more: told, they read it again (a
        // notice that fails is a notice missed, not a renewal that failed: the token is spent and the renewal stands)
        try {
            events.sessionChanged(sessionId)
        } catch (failed: RuntimeException) {
            LOG.warn("Could not tell the other instances that session {} changed: {}", sessionId, failed.message)
        }

        hold(ctx)
        val now = stillWhatTheUserIs(ctx) { it.login == ctx.userName && it.roles == ctx.roles } ?: return null

        LOG.info("Session refreshed for user: {} ({})", userName, existing.userId)
        return Opened(ctx, now)
    }

    /** Expired from its instant on, as the token from its second on: the token never ends later than the session. */
    private fun accessExpired(ctx: AccessContext): Boolean = !clock.instant().isBefore(ctx.expiresAt)

    fun getBySessionId(sessionId: String): AccessContext? {
        // Try in-memory cache first
        // An access token past its time answers for nothing, but the session stays: its refresh token is still good
        // for its own window. (The token expires at the session's second, cut down, so it never outlives it.)
        var ctx = bySessionId[sessionId]
        if (ctx != null) {
            if (!accessExpired(ctx)) return ctx
            // another instance may have renewed it: this copy goes, and the database says what the session is now
            release(ctx)
        }

        // Fall back to DB (e.g. after server restart, a session made on another instance, or one renewed there)
        val droppedBefore = dropped.get()
        ctx = sessionStore.findBySessionId(sessionId) ?: return null
        if (accessExpired(ctx)) return null

        // held only if nothing was let go of since the read: an end that came meanwhile may be this session's
        if (dropped.get() == droppedBefore) {
            hold(ctx)
            // and one that came between the check and the hold still wins
            if (dropped.get() != droppedBefore) release(ctx)
        }
        return ctx
    }

    fun removeBySessionId(sessionId: String) {
        // let go of before the row goes, so that it stops answering at once, and again after: a read that found the
        // row in between would otherwise put the session back, with nothing left to take it out
        drop(sessionId)
        sessionStore.deleteBySessionId(sessionId)
        drop(sessionId)
        events.sessionEnded(sessionId)
        LOG.info("Session removed: sessionId={}", sessionId)
    }

    /**
     * Ends the session of [refreshToken] (a sign-out). The database says whether the token is a session's current one:
     * a copy held here may be older — a token spent since, here or on another instance — and is let go of.
     */
    fun removeByRefreshToken(refreshToken: String): Boolean {
        val stored = sessionStore.findByRefreshToken(refreshToken)
        if (stored == null) {
            refreshTokenIndex[refreshToken]?.let(::drop)
            refreshTokenIndex.remove(refreshToken)
            // a row this server cannot restore (an older format) still ends
            sessionStore.deleteByRefreshToken(refreshToken)
            return false
        }
        removeBySessionId(stored.sessionId)
        return true
    }

    /**
     * Ends every session of the user — here, in the database, and on the other instances —, so that no token decides
     * with what the user no longer is. The rows go in the caller's transaction, if there is one.
     *
     * @return the ids of the sessions ended
     */
    fun endSessionsOf(userId: Long): Set<String> {
        val ids = LinkedHashSet(sessionStore.sessionIdsOf(userId))
        bySessionId.values.filter { it.userId == userId }.mapTo(ids) { it.sessionId }
        sessionStore.deleteByUser(userId)
        endSessions(ids)
        if (ids.isNotEmpty()) LOG.info("Sessions of user {} ended: {}", userId, ids.size)
        return ids
    }

    /** Lets go of the copies of [sessionIds] and tells the other instances: they ended. */
    fun endSessions(sessionIds: Collection<String>) {
        for (sessionId in sessionIds) {
            drop(sessionId)
            events.sessionEnded(sessionId)
        }
    }

    /**
     * Tells the other instances that the sessions of [userId] were ended, for what is signed in as the user there —
     * a remote view, which would only find its session ended at its next action — to check its session at once
     * ([SessionEvents.userSessionsEnded]). A notice that fails is a notice missed, not a failure of the change that
     * ended them.
     */
    fun tellUserSessionsEnded(userId: Long) {
        try {
            events.userSessionsEnded(userId)
        } catch (failed: RuntimeException) {
            LOG.warn("Could not tell the other instances that the sessions of user {} ended: {}", userId, failed.message)
        }
    }

    /** Drops the sessions whose refresh token can no longer be used, from memory and from the database. */
    fun evictExpired() {
        // Evict from in-memory cache
        val now = Instant.now(clock)
        val it = bySessionId.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (now.isAfter(entry.value.expiresAt.plus(refreshTokenTtl))) {
                refreshTokenIndex.remove(entry.value.refreshToken)
                it.remove()
                LOG.debug("Evicted expired session from cache: sessionId={}", entry.key)
            }
        }

        // Evict from DB
        sessionStore.deleteExpired(now.minus(refreshTokenTtl))
    }
}
