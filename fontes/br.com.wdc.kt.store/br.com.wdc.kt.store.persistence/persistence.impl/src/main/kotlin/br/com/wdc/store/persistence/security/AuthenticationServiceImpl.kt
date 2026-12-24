package br.com.wdc.store.persistence.security

import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.api.security.Scram
import br.com.wdc.framework.api.security.ScramVerifier
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.framework.domain.security.AuthResult
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.framework.domain.security.ChallengeResult
import br.com.wdc.store.domain.security.Role
import br.com.wdc.framework.domain.security.SecurityContext
import br.com.wdc.store.domain.user.LoginKey
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.persistence.repository.user.UserRepositoryImpl
import br.com.wdc.store.domain.security.IntentSignKeys
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.time.toKotlinInstant

/**
 * Signs users in with SCRAM-SHA-256 ([Scram]) against the verifier each user has in the database, and keeps the
 * sessions ([AccessContextCache]).
 *
 * The answers do not tell whether a user exists: an unknown user gets a challenge with made-up parameters, the same
 * for the same name, and a refusal costs the same work. Failed sign-ins on one account are slowed down
 * ([LoginThrottle]), whichever way they come in.
 */
class AuthenticationServiceImpl(
    jwtSecret: String,
    refreshTokenTtlDays: Int = 7,
    private val throttle: LoginThrottle = LoginThrottle(),
    /** How the backend instances tell each other that a session ended ([SessionEvents]). */
    sessionEvents: SessionEvents = SessionEvents.LOCAL,
) : AuthenticationService, IntentSignKeys {

    companion object {
        private val LOG = Log.getLogger("AuthenticationServiceImpl")
        private const val HMAC_ALGORITHM = "HmacSHA256"

        /** The width of `EN_AUTH_NONCE.USERNAME`. */
        private const val MAX_NONCE_USER = 100
    }

    // before the cache: it starts hearing the other instances as it is made, and what it hears goes to these lists
    private val userListeners = CopyOnWriteArrayList<(userId: Long) -> Unit>()

    private val missedListeners = CopyOnWriteArrayList<() -> Unit>()

    /** The users' keys that sign their web clients' addresses ([IntentSignKeys]): one per user, kept. */
    private val intentSecrets = IntentSecretStore()

    override fun of(userId: Long): String = intentSecrets.getOrCreate(userId)

    private val cache = AccessContextCache(
        jwtSecret = jwtSecret,
        refreshTokenTtlDays = refreshTokenTtlDays,
        events = sessionEvents,
        onUserEndedElsewhere = ::userSessionsEnded,
        onNoticesMissed = ::noticesMissed,
    )
    private val nonceStore = NonceStore()
    private val persistentLogins = PersistentLoginStore()

    init {
        // the sign-in counters exist from the start, at zero
        SecurityMeters.signedIn
    }
    private val scram = Scram(JceCryptoProvider())

    /** The key of the made-up salts: derived from the JWT secret, so they stay the same across restarts. */
    private val decoySaltKey = hmac("wdc-store-scram-decoy".toByteArray(StandardCharsets.UTF_8), jwtSecret.toByteArray(StandardCharsets.UTF_8))

    /** What an unknown user's proof is checked against, so a refusal takes the same work either way. */
    private val decoyVerifier = scram.verifier("decoy", ByteArray(ScramVerifier.SALT_SIZE), 1)

    override suspend fun challenge(userName: String): ChallengeResult {
        val verifier = ScramVerifier.parse(findUser(userName)?.password)
        val salt = verifier?.salt ?: decoySalt(userName)
        val iterations = verifier?.iterations ?: ScramVerifier.DEFAULT_ITERATIONS
        // the nonce is the user's, however the name is typed: made for the login's key, and used up for it
        val nonce = nonceStore.generate(nonceUser(userName))
        val expiresAt = nonceStore.expiresAt(nonce)!!
        return ChallengeResult(nonce, Base64.getEncoder().encodeToString(salt), iterations, expiresAt.toKotlinInstant())
    }

    override suspend fun login(userName: String, proof: String, nonce: String, persistent: Boolean): AuthResult? {
        // counted before it is judged: attempts sent together cannot all pass before any of them counts
        try {
            throttle.attempt(userName)
        } catch (e: TooManyRequestsException) {
            SecurityMeters.throttled.increment()
            throw e
        }

        val user = findUser(userName)
        val verifier = ScramVerifier.parse(user?.password)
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
            SecurityMeters.refused.increment()
            LOG.warn("Login refused: {}", if (!nonceOk) "invalid, expired or foreign nonce" else "wrong credentials")
            return null
        }
        throttle.succeeded(userName)

        // null: the user's roles or login changed while the session was being made — signed in with what the user
        // no longer is, so not signed in
        val session = cache.createSession(user.id!!, user.userName!!, Role.names(Role.parse(user.roles))) ?: return null
        // and so with the password: a change of it that came while the session was being made ended the sessions it
        // found, and this one — proved with the old password — was not there to be found. It ends here.
        if (UserRepositoryImpl.verifierOf(user.id!!) != user.password) {
            cache.removeBySessionId(session.sessionId)
            LOG.info("Session of user ({}) ended as it was made: the password changed meanwhile", user.id)
            return null
        }
        SecurityMeters.signedIn.increment()
        val accessToken = JwtUtil.create(session.sessionId, user.id!!, user.userName!!, session.expiresAt, cache.jwtSecret)
        val serverSignature = Base64.getEncoder().encodeToString(scram.serverSignature(verifier.serverKey, authMessage))
        // for the user as the proof was checked against — the row read above, not the one there is now: a password
        // changed since must not get a persistent sign-in proved with the old one
        val persistentToken = if (!persistent) null else
            persistentLogins.create(user.id!!, UserRepositoryImpl.sessionStampOf(user.userName, user.roles, user.password))

        return AuthResult(
            user.id!!, accessToken, session.refreshToken, session.expiresAt.toKotlinInstant(),
            serverSignature, persistentToken,
        )
    }

    override suspend fun refresh(refreshToken: String): AuthResult? {
        val session = cache.refresh(refreshToken) ?: return null
        SecurityMeters.renewed.increment()

        val accessToken = JwtUtil.create(session.sessionId, session.userId!!, session.userName!!,
            session.expiresAt, cache.jwtSecret)

        // a refresh proves nothing about the password: no server signature
        return AuthResult(session.userId!!, accessToken, session.refreshToken, session.expiresAt.toKotlinInstant(), "")
    }

    override suspend fun loginWithPersistentToken(token: String): AuthResult? {
        val entry = persistentLogins.find(token) ?: return null
        val user = UserRepositoryImpl.findById(entry.userId) ?: return null
        // a change of the user removes its persistent sign-ins; one given while the change was being committed is
        // still told apart by what the user was then
        if (UserRepositoryImpl.sessionStampOf(user.userName, user.roles, user.password) != entry.stamp) {
            persistentLogins.remove(token)
            LOG.info("A persistent token of user ({}) opened no session: the user changed since it was given", user.id)
            return null
        }
        val session = cache.createSession(user.id!!, user.userName!!, Role.names(Role.parse(user.roles))) ?: return null
        // as at a sign-in: a password changed while the session was being made ended the sessions it found, not this one
        if (UserRepositoryImpl.verifierOf(user.id!!) != user.password) {
            cache.removeBySessionId(session.sessionId)
            return null
        }
        SecurityMeters.signedIn.increment()
        val accessToken = JwtUtil.create(session.sessionId, user.id!!, user.userName!!, session.expiresAt, cache.jwtSecret)
        // nothing about the password was proved: no server signature
        return AuthResult(
            user.id!!, accessToken, session.refreshToken, session.expiresAt.toKotlinInstant(),
            "",
        )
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
        val transactions = StoreTransactions.BEAN.getOrNull()
        if (transactions == null) {
            tellUserSessionsEnded(userId)
            return
        }
        transactions.afterCommit {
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
     * The user's id, login, verifier and roles; `null` when there is no such user. Found by the login as a sign-in
     * compares it ([LoginKey]): "Admin " is `admin`, and the session carries the login as it is stored.
     */
    private fun findUser(userName: String): User? = UserRepositoryImpl.findByLogin(userName)

    /**
     * Whom a nonce is made for: the login's key, or its digest when the key is longer than the nonce's column — a name
     * no user can have (a login that long is refused where it is written), which still gets a challenge like any other.
     */
    private fun nonceUser(userName: String): String {
        val key = LoginKey.of(userName)
        if (key.length <= MAX_NONCE_USER) return key
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(StandardCharsets.UTF_8))
        return "#" + digest.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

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

    /**
     * Runs [evictExpired] on [executor], first after [firstAfterSeconds] (10 minutes) and then every [intervalSeconds]
     * (an hour): without it, the sessions and challenges that were never used again would only pile up. Closing the
     * result stops it.
     */
    fun startCleanup(executor: ScheduledExecutorService, firstAfterSeconds: Long = 600, intervalSeconds: Long = 3600): AutoCloseable {
        val task = executor.scheduleWithFixedDelay(
            {
                try {
                    evictExpired()
                } catch (e: Exception) {
                    LOG.error("Evicting expired sessions", e)
                }
            },
            firstAfterSeconds, intervalSeconds, TimeUnit.SECONDS,
        )
        return AutoCloseable { task.cancel(false) }
    }
}
