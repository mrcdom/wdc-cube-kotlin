package br.com.wdc.framework.auth

import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.api.security.Scram
import br.com.wdc.framework.api.security.ScramVerifier
import br.com.wdc.framework.commons.function.Registration
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.framework.domain.security.AuthResult
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.framework.domain.security.ChallengeResult
import br.com.wdc.framework.domain.security.SecurityContext
import br.com.wdc.framework.domain.security.LoginKey
import br.com.wdc.framework.persistence.transaction.TransactionScope
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toKotlinInstant

/**
 * Signs users in with SCRAM-SHA-256 ([Scram]) against the verifier each user has ([AuthUsers]), and keeps the
 * sessions ([AccessContextCache]) and their JWTs. Sessions and challenges are kept in the database ([AuthTables]), so
 * that any backend instance carries on what another began. What it is made with is in its [AuthSettings].
 *
 * The answers do not tell whether a user exists: an unknown user gets a challenge with made-up parameters, the same
 * for the same name, and a refusal costs the same work. Failed sign-ins on one account are slowed down
 * ([LoginThrottle]), whichever way they come in.
 *
 * It evicts what expired on the settings' scheduler ([evictExpired]), first after 10 minutes and then every hour, from
 * the moment it is made until it is closed: the server closes it with the rest of what it stops.
 */
class AuthenticationServiceImpl(settings: AuthSettings) : AuthenticationService, AutoCloseable {

    companion object {
        private val LOG = Log.getLogger("AuthenticationServiceImpl")
        private const val HMAC_ALGORITHM = "HmacSHA256"

        /** When the first eviction runs, and how often the next ones do. */
        internal val EVICTION_FIRST = 10.minutes
        internal val EVICTION_EVERY = 1.hours
    }

    // before the cache: it starts hearing the other instances as it is made, and what it hears goes to these lists
    private val userListeners = CopyOnWriteArrayList<(userId: Long) -> Unit>()

    private val missedListeners = CopyOnWriteArrayList<() -> Unit>()

    /** The application's users, as the settings gave them. */
    val users: AuthUsers = settings.users

    private val meters: AuthMeters = settings.meters

    private val cache = AccessContextCache(
        settings,
        onUserEndedElsewhere = ::userSessionsEnded,
        onNoticesMissed = ::noticesMissed,
    )
    private val nonceStore = NonceStore(settings.dsl, settings.tables)
    private val persistentLogins = PersistentLogins(settings.dsl, settings.tables)
    private val throttle = LoginThrottle(settings.dsl, settings.tables, settings.throttle)
    private val scram = Scram(JceCryptoProvider())

    /** The key of the made-up salts: derived from the JWT secret, so they stay the same across restarts. */
    private val decoySaltKey = hmac("wdc-store-scram-decoy".toByteArray(StandardCharsets.UTF_8), settings.jwtSecret.toByteArray(StandardCharsets.UTF_8))

    /** What an unknown user's proof is checked against, so a refusal takes the same work either way. */
    private val decoyVerifier = scram.verifier("decoy", ByteArray(ScramVerifier.SALT_SIZE), 1)

    // last: the eviction reads what is made above
    private val eviction: Registration = settings.scheduler.scheduleWithFixedDelay(
        {
            try {
                evictExpired()
            } catch (e: Exception) {
                LOG.error("Evicting expired sessions", e)
            }
        },
        EVICTION_FIRST, EVICTION_EVERY,
    )

    override suspend fun challenge(userName: String): ChallengeResult {
        val verifier = ScramVerifier.parse(findUser(userName)?.verifier)
        val salt = verifier?.salt ?: decoySalt(userName)
        val iterations = verifier?.iterations ?: ScramVerifier.DEFAULT_ITERATIONS
        // the nonce is the user's, however the name is typed: made for the login's key, and used up for it
        val issued = nonceStore.generate(nonceUser(userName))
        return ChallengeResult(
            issued.nonce, Base64.getEncoder().encodeToString(salt), iterations, issued.expiresAt.toKotlinInstant(),
        )
    }

    /**
     * A sign-in, a renewal or a sign-in by persistent token that succeeded, with the user as it was read last: what the
     * answer greets, with no read of its own. A change of the user committed after that read ends the session.
     */
    internal class Started(val result: AuthResult, val user: AuthUser)

    override suspend fun login(userName: String, proof: String, nonce: String, persistent: Boolean): AuthResult? =
        signIn(userName, proof, nonce, persistent)?.result

    /**
     * [login], with the user the session was checked against. A successful one asks seven statements: the failure
     * counted ahead, the user, the nonce used up, the count cleared, the session, the user read again, the persistent
     * sign-in.
     */
    internal suspend fun signIn(userName: String, proof: String, nonce: String, persistent: Boolean): Started? {
        // counted before it is judged: attempts sent together cannot all pass before any of them counts
        try {
            throttle.attempt(userName)
        } catch (e: TooManyRequestsException) {
            meters.throttled()
            throw e
        }

        val user = findUser(userName)
        val verifier = ScramVerifier.parse(user?.verifier)
        val authMessage = Scram.authMessage(userName, nonce)
        val proofBytes = try {
            Base64.getDecoder().decode(proof)
        } catch (_: IllegalArgumentException) {
            ByteArray(0)
        }
        // the nonce and the proof are both checked, and the proof even without a user: the same work for every refusal
        val nonceOk = nonceStore.consume(nonce, nonceUser(userName))
        val proofOk = scram.verifyProof(verifier ?: decoyVerifier, authMessage, proofBytes)

        if (user == null || verifier == null || !nonceOk || !proofOk) {
            meters.refused()
            LOG.warn("Login refused: {}", if (!nonceOk) "invalid, expired or foreign nonce" else "wrong credentials")
            return null
        }
        throttle.succeeded(userName)

        // null: the user's login, roles or password changed while the session was being made — a change that came then
        // ended the sessions it found, and this one was not there to be found. Signed in with what the user no longer
        // is, so not signed in: refused, and counted and logged as one.
        val opened = cache.open(user)
        if (opened == null) {
            meters.refused()
            LOG.warn("Login refused: user ({}) changed while the session was being made", user.id)
            return null
        }
        val session = opened.session
        val result = closingOnFailure(session) {
            val accessToken = JwtUtil.create(session.sessionId, user.id, user.login, session.expiresAt, cache.jwtSecret)
            val serverSignature = Base64.getEncoder()
                .encodeToString(scram.serverSignature(verifier.serverKey, authMessage))
            // for the user as the proof was checked against — the row read above, not the one there is now: a password
            // changed since must not get a persistent sign-in proved with the old one
            val persistentToken = if (!persistent) null else persistentLogins.create(user.id, user.stamp)
            AuthResult(
                user.id, accessToken, session.refreshToken, session.expiresAt.toKotlinInstant(),
                serverSignature, persistentToken,
            )
        }
        meters.signedIn()
        return Started(result, opened.user)
    }

    /**
     * What [block] makes of [session], just opened; a failure ends the session before it goes on. Nobody holds the
     * session yet: left open, it would stay until it expires.
     */
    private inline fun <T> closingOnFailure(session: AccessContext, block: () -> T): T = try {
        block()
    } catch (e: Throwable) {
        try {
            cache.removeBySessionId(session.sessionId)
        } catch (also: Throwable) {
            e.addSuppressed(also)
        }
        throw e
    }

    override suspend fun refresh(refreshToken: String): AuthResult? = renew(refreshToken)?.result

    /** [refresh], with the user the renewal read. */
    internal suspend fun renew(refreshToken: String): Started? {
        val opened = cache.renew(refreshToken) ?: return null
        val session = opened.session
        meters.renewed()

        val accessToken = JwtUtil.create(session.sessionId, session.userId!!, session.userName!!,
            session.expiresAt, cache.jwtSecret)

        // a refresh proves nothing about the password: no server signature
        val expiresAt = session.expiresAt.toKotlinInstant()
        val result = AuthResult(session.userId!!, accessToken, session.refreshToken, expiresAt, "")
        return Started(result, opened.user)
    }

    override suspend fun loginWithPersistentToken(token: String): AuthResult? = resume(token)?.result

    /** [loginWithPersistentToken], with the user the session was checked against. */
    internal suspend fun resume(token: String): Started? {
        val entry = persistentLogins.find(token) ?: return null
        val user = users.byId(entry.userId) ?: return null
        // a change of the user removes its persistent sign-ins; one given while the change was being committed is
        // still told apart by what the user was then
        if (user.stamp != entry.stamp) {
            persistentLogins.remove(token)
            LOG.info("A persistent token of user ({}) opened no session: the user changed since it was given", user.id)
            return null
        }
        // as at a sign-in: a change of the user while the session was being made ended the sessions it found, not this
        // one
        val opened = cache.open(user) ?: return null
        val session = opened.session
        val result = closingOnFailure(session) {
            val accessToken = JwtUtil.create(session.sessionId, user.id, user.login, session.expiresAt, cache.jwtSecret)
            // nothing about the password was proved: no server signature
            AuthResult(user.id, accessToken, session.refreshToken, session.expiresAt.toKotlinInstant(), "")
        }
        meters.signedIn()
        return Started(result, opened.user)
    }

    override suspend fun logout(refreshToken: String?, persistentToken: String?) {
        if (!persistentToken.isNullOrBlank()) persistentLogins.remove(persistentToken)
        if (!refreshToken.isNullOrBlank()) cache.removeByRefreshToken(refreshToken)
    }

    override suspend fun endSessionsOf(userId: Long) {
        val ended = cache.endSessionsOf(userId)
        persistentLogins.removeAllOf(userId)
        // Once the change commits, again, and by the user, not by the sessions found now: a read under way may put
        // one of those back from a row its transaction still saw, and a sign-in or renewal that came before the
        // commit made a session with what the user still was — which was not there to be found.
        //
        // And only then are the remote views signed in as the user told to check their session: before the commit
        // the user could still sign in to one with what they are about to stop being, and a change that is rolled
        // back signs no one out. Outside a transaction, "once it commits" is now.
        val transaction = TransactionScope.current()
        if (transaction == null) {
            tellUserSessionsEnded(userId)
            return
        }
        transaction.afterCommit {
            // The passes over the sessions first: the remote views told check their session, and must not find one a
            // read under way put back. Then the views of this instance and the other instances, whatever happened to
            // the passes (a database that is slow to answer): one step failing must not leave the user's remote views
            // signed in with no one the wiser.
            try {
                cache.endSessions(ended)
                cache.endSessionsOf(userId)
                persistentLogins.removeAllOf(userId)
            } finally {
                tellUserSessionsEnded(userId)
            }
        }
    }

    // :: What is signed in as a user on this instance: the remote views

    /**
     * Calls [listener] with the id of each user whose sessions were ended ([endSessionsOf]) — here, once the change
     * that ended them is committed, or on another instance, which told this one ([SessionEvents]). For what is signed
     * in as the user on this instance: a remote view, whose presenters run here, holds a session too, but would only
     * find it ended at its next action; told, it checks its session at once. Closing the result stops it.
     *
     * The listener runs on the thread that brought the notice — a request's, the mesh's, the database listener's:
     * it must not take long.
     */
    fun onUserSessionsEnded(listener: (userId: Long) -> Unit): AutoCloseable {
        userListeners += listener
        return AutoCloseable { userListeners -= listener }
    }

    /**
     * Calls [listener] when notices of the other instances may have been missed (the connection that brings them was
     * lost and is back): a user's sessions may have been ended meanwhile, and nobody said so. The copies of the
     * sessions held here were let go of first, so whoever keeps a user signed in asks for its session again then, and
     * finds it in the database or not. Closing the result stops it.
     */
    fun onNoticesMissed(listener: () -> Unit): AutoCloseable {
        missedListeners += listener
        return AutoCloseable { missedListeners -= listener }
    }

    /** The sessions of [userId] were ended here: this instance's listeners hear it, and the other instances are told. */
    private fun tellUserSessionsEnded(userId: Long) {
        userSessionsEnded(userId)
        cache.tellUserSessionsEnded(userId)
    }

    private fun userSessionsEnded(userId: Long) {
        for (listener in userListeners) {
            try {
                listener(userId)
            } catch (e: Exception) {
                LOG.error("Telling that the sessions of user {} ended", userId, e)
            }
        }
    }

    private fun noticesMissed() {
        for (listener in missedListeners) {
            try {
                listener()
            } catch (e: Exception) {
                LOG.error("Telling that notices of ended sessions may have been missed", e)
            }
        }
    }

    /** The sessions this instance holds in memory now. */
    val liveSessions: Int get() = cache.liveSessions

    override fun resolveToken(jwtToken: String): SecurityContext? {
        val claims = JwtUtil.validate(jwtToken, cache.jwtSecret) ?: return null
        val sessionId = claims.sessionId ?: return null
        return cache.getBySessionId(sessionId)
    }

    /**
     * The user whose login this is ([AuthUsers.byLogin]), found by the login as a sign-in compares it ([LoginKey]):
     * "Admin " is `admin`, and the session carries the login as it is stored. `null` when there is none.
     */
    private fun findUser(userName: String): AuthUser? = users.byLogin(userName)

    /**
     * Whom a nonce is made for: the login's key, or its digest when the key is longer than the nonce's column — a name
     * no user can have (a login that long is refused where it is written), which still gets a challenge like any other.
     */
    private fun nonceUser(userName: String): String = LoginThrottle.storedName(userName)

    /** A made-up salt for a user that does not exist: the same for the same name, unrelated to any real one. */
    private fun decoySalt(userName: String): ByteArray =
        // from the name exactly as the user is looked up by — its key: a name normalised here and not there would tell
        // an existing user from an unknown one (another way of typing it changes the salt of one and not of the other)
        hmac(decoySaltKey, LoginKey.of(userName).toByteArray(StandardCharsets.UTF_8)).copyOf(ScramVerifier.SALT_SIZE)

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance(HMAC_ALGORITHM).apply { init(SecretKeySpec(key, HMAC_ALGORITHM)) }.doFinal(data)

    /** Drops the expired sessions and persistent sign-ins, the challenges nobody answered and the forgotten failures. */
    fun evictExpired() {
        cache.evictExpired()
        nonceStore.evictExpired()
        persistentLogins.evictExpired()
        throttle.evictExpired()
    }

    /** Stops the eviction. The sessions and the tables stay as they are. */
    override fun close() {
        eviction.remove()
    }
}
