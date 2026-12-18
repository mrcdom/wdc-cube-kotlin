package br.com.wdc.store.persistence.security

import java.security.MessageDigest
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.domain.security.AuthResult
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.domain.security.ChallengeResult
import br.com.wdc.store.domain.security.JceCryptoProvider
import br.com.wdc.store.domain.security.Role
import br.com.wdc.store.domain.security.Scram
import br.com.wdc.store.domain.security.ScramVerifier
import br.com.wdc.store.domain.security.SecurityContext
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.LoginKey
import br.com.wdc.store.persistence.repository.user.UserRepositoryImpl
import java.nio.charset.StandardCharsets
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
) : AuthenticationService {

    companion object {
        private val LOG = Log.getLogger("AuthenticationServiceImpl")
        private const val HMAC_ALGORITHM = "HmacSHA256"

        /** The width of `EN_AUTH_NONCE.USERNAME`. */
        private const val MAX_NONCE_USER = 100
    }

    // before the cache: it starts hearing the other instances as it is made, and what it hears goes to these lists
    private val userListeners = CopyOnWriteArrayList<(userId: Long) -> Unit>()

    private val missedListeners = CopyOnWriteArrayList<() -> Unit>()

    private val cache = AccessContextCache(
        jwtSecret = jwtSecret,
        intentSecretStore = IntentSecretStore(),
        refreshTokenTtlDays = refreshTokenTtlDays,
        events = sessionEvents,
        onUserEndedElsewhere = ::userSessionsEnded,
        onNoticesMissed = ::noticesMissed,
    )
    private val nonceStore = NonceStore()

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

    override suspend fun login(userName: String, proof: String, nonce: String): AuthResult? {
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
        val accessToken = JwtUtil.create(session.sessionId, user.id!!, user.userName!!, cache.accessTokenTtl, cache.jwtSecret)
        val serverSignature = Base64.getEncoder().encodeToString(scram.serverSignature(verifier.serverKey, authMessage))

        return AuthResult(
            user.id!!, accessToken, session.refreshToken, session.expiresAt.toKotlinInstant(),
            session.publicKeyBase64, session.intentSignSecret, serverSignature,
            // of the very row the proof was checked against (and found unchanged just above)
            userStamp = UserRepositoryImpl.sessionStampOf(
                userName = user.userName,
                roles = user.roles,
                verifier = user.password,
            ),
            displayName = user.name,
)
    }

    override suspend fun refresh(refreshToken: String): AuthResult? {
        val session = cache.refresh(refreshToken) ?: return null
        SecurityMeters.renewed.increment()

        val accessToken = JwtUtil.create(session.sessionId, session.userId!!, session.userName!!,
            cache.accessTokenTtl, cache.jwtSecret)

        // a refresh proves nothing about the password: no server signature
        return AuthResult(session.userId!!, accessToken, session.refreshToken, session.expiresAt.toKotlinInstant(), session.publicKeyBase64, session.intentSignSecret, "")
    }

    override suspend fun logout(refreshToken: String) {
        cache.removeByRefreshToken(refreshToken)
    }

    override suspend fun endSessionsOf(userId: Long) {
        val ended = cache.endSessionsOf(userId)
        // Once the change commits, again, and by the user, not by the sessions found now: a read under way may put
        // one of those back from a row its transaction still saw, and a sign-in or renewal that came before the
        // commit made a session with what the user still was — which was not there to be found.
        //
        // And only then are the ones signed in as the user without a session told (the remote views): before the
        // commit the user could still sign in to one with what they are about to stop being, and a change that is
        // rolled back signs no one out. Outside a transaction, "once it commits" is now.
        val transactions = StoreTransactions.BEAN.getOrNull()
        if (transactions == null) {
            tellUserSessionsEnded(userId)
            return
        }
        transactions.afterCommit {
            // The remote views of this instance first — telling them only starts their own work, and needs nothing
            // that can fail —, and the other instances last, whatever happens to the passes over the sessions in
            // between (a database that is slow to answer, a notice that fails): one step failing must not leave the
            // user's remote views signed in with no one the wiser.
            userSessionsEnded(userId)
            try {
                cache.endSessions(ended)
                cache.endSessionsOf(userId)
            } finally {
                cache.tellUserSessionsEnded(userId)
            }
        }
    }

    // :: What is signed in as a user and holds no session

    /**
     * Calls [listener] with the id of each user whose sessions were ended ([endSessionsOf]) — here, once the change
     * that ended them is committed, or on another instance, which told this one ([SessionEvents]). For what is signed
     * in as the user on this instance and holds no session to be refused: a remote view, whose presenters run here.
     * Closing the result stops it.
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
     * lost and is back): a user's sessions may have been ended meanwhile, and nobody said so. Whoever keeps a user
     * signed in checks it against the database then ([userStamp]). Closing the result stops it.
     */
    fun onNoticesMissed(listener: () -> Unit): AutoCloseable {
        missedListeners += listener
        return AutoCloseable { missedListeners -= listener }
    }

    /**
     * What the sessions of user [userId] stand on — the login, the roles and the password's verifier — as one value:
     * it changes when any of them does (a password written again gets a new salt, so even the same password changes
     * it). `null` when there is no such user. Kept at a sign-in and compared later, it tells whether the user is still
     * what they signed in as, when no notice can be trusted to have said so ([onNoticesMissed]).
     */
    fun userStamp(userId: Long): String? = UserRepositoryImpl.sessionStampOf(userId)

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

    /** Drops the expired sessions, the challenges nobody answered and the forgotten failures. */
    fun evictExpired() {
        cache.evictExpired()
        nonceStore.evictExpired()
        throttle.evictExpired()
    }

    /**
     * Runs [evictExpired] every [intervalSeconds] on [executor]: without it, the sessions and challenges that were
     * never used again would only pile up. Closing the result stops it.
     */
    fun startCleanup(executor: ScheduledExecutorService, intervalSeconds: Long = 60): AutoCloseable {
        val task = executor.scheduleWithFixedDelay(
            {
                try {
                    evictExpired()
                } catch (e: Exception) {
                    LOG.error("Evicting expired sessions", e)
                }
            },
            intervalSeconds, intervalSeconds, TimeUnit.SECONDS,
        )
        return AutoCloseable { task.cancel(false) }
    }
}
