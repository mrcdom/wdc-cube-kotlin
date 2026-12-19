package br.com.wdc.store.persistence.security

import br.com.wdc.framework.commons.log.Log
import java.security.KeyPairGenerator
import java.security.SecureRandom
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
    val jwtSecret: String,
    private val intentSecretStore: IntentSecretStore,
    refreshTokenTtlDays: Int = 7,
    /** The time, for the access token's expiry and the refresh token's window; a test passes its own. */
    private val clock: Clock = Clock.systemUTC(),
    /** How the other instances learn that a session ended here, and this one learns of theirs. */
    private val events: SessionEvents = SessionEvents.LOCAL,
    /** Told when another instance says it ended the sessions of a user: for what is signed in as the user here, such as a remote view, to check its session at once. */
    private val onUserEndedElsewhere: (userId: Long) -> Unit = {},
    /** Told, after the copies held here are let go of, when notices of the other instances may have been missed. */
    private val onNoticesMissed: () -> Unit = {},
) {

    companion object {
        private val LOG = Log.getLogger("AccessContextCache")
        private const val RSA_KEY_SIZE = 2048
        private val ACCESS_TOKEN_TTL = Duration.ofMinutes(30)

        private fun generateRsaKeyPair(): java.security.KeyPair {
            val gen = KeyPairGenerator.getInstance("RSA")
            gen.initialize(RSA_KEY_SIZE, SecureRandom())
            return gen.generateKeyPair()
        }
    }

    private val refreshTokenTtl: Duration = Duration.ofDays(refreshTokenTtlDays.toLong())

    private val sessionStore = SessionStore(jwtSecret)
    private val bySessionId = ConcurrentHashMap<String, AccessContext>()
    private val refreshTokenIndex = ConcurrentHashMap<String, String>() // refreshToken → sessionId

    /** How many times a copy was let go of: a read from the database holds its result only if this did not change. */
    private val dropped = AtomicLong()

    val accessTokenTtl: Duration get() = ACCESS_TOKEN_TTL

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

    /** Drops [sessionId] from memory only: it ended elsewhere, which already took it out of the database. */
    private fun forget(sessionId: String) {
        SecurityMeters.endedElsewhere.increment()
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

    /**
     * A session for a user who just proved who they are; `null` when the user's login or roles changed while it was
     * being made (the sign-in is then to be done again).
     */
    fun createSession(userId: Long, userName: String, roles: Set<String>): AccessContext? {
        val keyPair = generateRsaKeyPair()
        val sessionId = UUID.randomUUID().toString()
        val refreshToken = UUID.randomUUID().toString()
        val expiresAt = Instant.now(clock).plus(ACCESS_TOKEN_TTL)
        val intentSignSecret = intentSecretStore.getOrCreate(userId)

        val ctx = AccessContext(sessionId, userId, userName, roles, keyPair, expiresAt, refreshToken, intentSignSecret)

        hold(ctx)
        sessionStore.save(ctx)
        if (!stillWhatTheUserIs(ctx)) return null

        LOG.info("Session created for user: {} ({}) sessionId={}", userName, userId, sessionId)
        return ctx
    }

    /**
     * Whether [ctx], just stored, carries the login and roles the user has now. The user was read before the session
     * was made (and making its key takes a while): a change of roles or login that came in between ended the sessions
     * it found, and this one was not there to be found. It ends here.
     */
    private fun stillWhatTheUserIs(ctx: AccessContext): Boolean {
        val current = sessionStore.currentUser(ctx.userId!!)
        if (current != null && current.first == ctx.userName && current.second == ctx.roles) return true
        removeBySessionId(ctx.sessionId)
        LOG.info("Session of user ({}) ended as it was made: the user changed meanwhile", ctx.userId)
        return false
    }

    /**
     * Renews a session: a new one, with a new refresh token and a new key, and the user's roles and login **as stored
     * now** — a renewal does not carry the ones signed in with. `null` if the refresh token is unknown, already spent
     * or past its window, or the user no longer exists (the session then ends).
     */
    fun refresh(refreshToken: String): AccessContext? {
        // Try in-memory first, fall back to DB
        var sessionId = refreshTokenIndex[refreshToken]
        var existing: AccessContext? = if (sessionId != null) bySessionId[sessionId] else null

        if (existing == null) {
            // Try DB (e.g. after server restart)
            existing = sessionStore.findByRefreshToken(refreshToken)
            if (existing == null) return null
            sessionId = existing.sessionId
            // Load intentSignSecret (SessionStore doesn't store it)
            val intentSignSecret = intentSecretStore.getOrCreate(existing.userId!!)
            existing = AccessContext(
                existing.sessionId, existing.userId, existing.userName,
                existing.roles, existing.rsaKeyPair, existing.expiresAt,
                existing.refreshToken, intentSignSecret
            )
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
        val (userName, roles) = sessionStore.currentUser(existing.userId!!) ?: run {
            removeBySessionId(existing.sessionId)
            LOG.info("Session of a user that no longer exists ended: ({})", existing.userId)
            return null
        }

        // The new session is made and stored first, and only then is the old token spent. A failure on the way
        // (making the key, the database) leaves the old session as it was, to be renewed again; had the token been
        // spent first, a hiccup here signed the user out.
        val newSessionId = UUID.randomUUID().toString()
        val newRefreshToken = UUID.randomUUID().toString()
        val expiresAt = Instant.now(clock).plus(ACCESS_TOKEN_TTL)
        val intentSignSecret = intentSecretStore.getOrCreate(existing.userId!!)
        val ctx = AccessContext(newSessionId, existing.userId, userName, roles,
            generateRsaKeyPair(), expiresAt, newRefreshToken, intentSignSecret)
        sessionStore.save(ctx)

        // a refresh token is spent once: the database decides who spends it, even when two calls with the same token
        // arrive together, here or on two instances; the loser gets nothing (as with a token already spent)
        val spent = try {
            sessionStore.consume(
                sessionId = sessionId!!,
                refreshToken = refreshToken,
            )
        } catch (failed: RuntimeException) {
            sessionStore.deleteBySessionId(newSessionId)
            throw failed
        }
        drop(sessionId)
        refreshTokenIndex.remove(refreshToken)
        if (!spent) {
            sessionStore.deleteBySessionId(newSessionId)
            LOG.info("Refresh token already spent for user: {} ({})", existing.userName, existing.userId)
            return null
        }
        // the old session ends here and, through the events, on the other instances (a notice that fails is a
        // notice missed, not a renewal that failed: the token is spent and the new session stands)
        try {
            events.sessionEnded(sessionId)
        } catch (failed: RuntimeException) {
            LOG.warn("Could not tell the other instances that session {} ended: {}", sessionId, failed.message)
        }

        hold(ctx)
        if (!stillWhatTheUserIs(ctx)) return null

        LOG.info("Session refreshed for user: {} ({}) newSessionId={}", userName, existing.userId, newSessionId)
        return ctx
    }

    private fun accessExpired(ctx: AccessContext): Boolean = clock.instant().isAfter(ctx.expiresAt)

    fun getBySessionId(sessionId: String): AccessContext? {
        // Try in-memory cache first
        // An access token past its time answers for nothing, but the session stays: its refresh token is still good
        // for its own window. (The token itself is accepted through the whole second it expires in, and the session
        // expires at an instant inside that second: ending the session here signed out a user who called just then.)
        var ctx = bySessionId[sessionId]
        if (ctx != null) return ctx.takeUnless(::accessExpired)

        // Fall back to DB (e.g. after server restart, or a session made on another instance)
        val droppedBefore = dropped.get()
        ctx = sessionStore.findBySessionId(sessionId) ?: return null
        if (accessExpired(ctx)) return null

        // Load intentSignSecret (SessionStore doesn't store it)
        val intentSignSecret = intentSecretStore.getOrCreate(ctx.userId!!)
        ctx = AccessContext(
            ctx.sessionId, ctx.userId, ctx.userName,
            ctx.roles, ctx.rsaKeyPair, ctx.expiresAt,
            ctx.refreshToken, intentSignSecret
        )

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
            // a row this server cannot restore (older format, another secret) still ends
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
