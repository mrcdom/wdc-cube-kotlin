package br.com.wdc.store.test.security

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.security.CryptoProvider
import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.api.security.PasswordVerifiers
import br.com.wdc.framework.api.security.Scram
import br.com.wdc.framework.api.security.ScramVerifier
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.framework.api.session.SessionStructs
import br.com.wdc.framework.api.session.SessionStructs.SignedIn
import br.com.wdc.framework.api.session.SignIn
import br.com.wdc.framework.api.session.SignInChallenge
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.framework.domain.security.ChallengeResult
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.test.util.respond
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_LOGIN_FAILURE
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import br.com.wdc.framework.auth.AuthenticationServiceImpl
import br.com.wdc.framework.auth.LoginThrottle
import br.com.wdc.framework.api.session.UserSession
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.NeverScheduled
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.extension.RegisterExtension
import br.com.wdc.store.persistence.StoreRepositoryBootstrap.authSettings
import br.com.wdc.store.persistence.StoreRepositoryBootstrap.STORE_DSL

/** A clock the test moves. */
private class MovableClock(var now: Instant = Instant.parse("2026-11-25T10:00:00Z")) : Clock() {
    override fun getZone() = ZoneOffset.UTC
    override fun withZone(zone: java.time.ZoneId) = this
    override fun instant() = now
}

/**
 * Failed sign-ins on one account wait longer and longer; a success, or an hour, clears them. The count is in the
 * database: instances sharing it count as one.
 */
class LoginThrottleTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-login-throttle")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val clock = MovableClock()
    private val throttle = LoginThrottle(STORE_DSL, policy = LoginThrottle.Policy(clock = clock))

    @Test
    fun attemptsSentTogether_areHeldToTheSameCount_asOneAfterTheOther() {
        // checked and counted in two steps, thirty attempts sent at once were all let through before any counted
        val passed = java.util.concurrent.atomic.AtomicInteger()
        val refused = java.util.concurrent.atomic.AtomicInteger()
        val start = java.util.concurrent.CountDownLatch(1)
        val threads = (1..30).map {
            Thread.ofVirtual().start {
                start.await()
                try {
                    LoginThrottle(STORE_DSL, policy = LoginThrottle.Policy(clock = clock)).attempt("jdoe")
                    passed.incrementAndGet()
                } catch (_: TooManyRequestsException) {
                    refused.incrementAndGet()
                }
            }
        }
        start.countDown()
        threads.forEach { it.join() }

        assertEquals(6, passed.get(), "the five free ones, and the one that starts the wait")
        assertEquals(24, refused.get())
    }

    @Test
    fun anAttempt_isCountedBeforeItIsJudged_andASuccessClearsIt() {
        repeat(6) { throttle.attempt("jdoe") }
        assertEquals(30, assertFailsWith<TooManyRequestsException> { throttle.attempt("jdoe") }.retryAfterSeconds)
        // a refused attempt is not counted: the wait does not grow by knocking
        assertEquals(30, assertFailsWith<TooManyRequestsException> { throttle.attempt("jdoe") }.retryAfterSeconds)

        clock.now = clock.now.plusSeconds(31)
        throttle.attempt("jdoe")
        throttle.succeeded("jdoe")
        repeat(6) { throttle.attempt("jdoe") }
    }

    @Test
    fun fiveFailuresAreFree_thenEachOneWaits_doublingTheWait() {
        // the sixth attempt still passes (five counted before it), and it starts the wait for the next one
        repeat(6) { throttle.attempt("jdoe") }
        assertEquals(30, assertFailsWith<TooManyRequestsException> { throttle.attempt("jdoe") }.retryAfterSeconds)
        assertFailsWith<TooManyRequestsException> { throttle.attempt("JDOE ") }

        clock.now = clock.now.plusSeconds(31)
        throttle.attempt("jdoe")
        assertEquals(60, assertFailsWith<TooManyRequestsException> { throttle.attempt("jdoe") }.retryAfterSeconds)

        throttle.attempt("jroe")
    }

    @Test
    fun aSuccess_clearsTheCount_andAnHourForgetsIt() {
        repeat(6) { throttle.attempt("jdoe") }
        throttle.succeeded("jdoe")
        // counted from zero again: six more pass, where a seventh in a row would have waited
        repeat(6) { throttle.attempt("jdoe") }

        repeat(6) { throttle.attempt("jroe") }
        clock.now = clock.now.plus(Duration.ofMinutes(61))
        // forgotten, not just waited out: the count starts over, so six pass again
        repeat(6) { throttle.attempt("jroe") }
    }

    @Test
    fun theWait_hasACeiling() {
        repeat(6) { throttle.attempt("jdoe") }
        // a refused attempt is not counted: each wait is let pass before the next attempt counts
        for (wait in listOf(30L, 60L, 120L, 240L, 480L, 15 * 60L, 15 * 60L)) {
            assertEquals(wait, assertFailsWith<TooManyRequestsException> { throttle.attempt("jdoe") }.retryAfterSeconds)
            clock.now = clock.now.plusSeconds(wait)
            throttle.attempt("jdoe")
        }
    }

    @Test
    fun failuresOnTwoInstances_countAsOne() {
        val other = LoginThrottle(STORE_DSL, policy = LoginThrottle.Policy(clock = clock))
        repeat(3) { throttle.attempt("jdoe") }
        repeat(3) { other.attempt("jdoe") }

        assertFailsWith<TooManyRequestsException> { throttle.attempt("jdoe") }
        assertFailsWith<TooManyRequestsException> { other.attempt("jdoe") }

        other.succeeded("jdoe")
        throttle.attempt("jdoe")
    }

    @Test
    fun failuresAtTheSameTime_areAllCounted() {
        // all free, so none is refused for the wait; eight at once fit in the rounds an attempt reads the row again
        val threads = (1..8).map {
            Thread.ofVirtual().start { LoginThrottle(STORE_DSL, policy = LoginThrottle.Policy(freeFailures = 20, clock = clock)).attempt("jdoe") }
        }
        threads.forEach { it.join() }

        val failures = StoreDSLContext.BEAN.get().select(EN_LOGIN_FAILURE.FAILURES).from(EN_LOGIN_FAILURE)
            .where(EN_LOGIN_FAILURE.USERNAME.eq("jdoe")).fetchOne(EN_LOGIN_FAILURE.FAILURES)
        assertEquals(8, failures)
    }

    @Test
    fun aVeryLongName_isCountedToo() {
        val name = "x".repeat(300)
        repeat(6) { throttle.attempt(name) }
        assertFailsWith<TooManyRequestsException> { throttle.attempt(name.uppercase()) }
    }

    @Test
    fun evictExpired_dropsTheForgottenFailures() {
        repeat(6) { throttle.attempt("jdoe") }
        clock.now = clock.now.plus(Duration.ofMinutes(61))
        throttle.evictExpired()
        assertEquals(0, StoreDSLContext.BEAN.get().fetchCount(EN_LOGIN_FAILURE))
    }
}

/** Signing in through the session's actions over HTTP, with SCRAM-SHA-256: what the exchange proves, and what it does not tell. */
class ScramLoginTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-scram-login", jwtSecret = "scram-login-secret-0123456789-0123")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    /** A client of the session's actions over HTTP, with no session of its own. */
    private inner class Client {
        private val actions = env.anonymousActions()

        suspend fun challenge(userName: String): ChallengeResult {
            val c = actions.run(SignInChallenge(userName)).challenge
            return ChallengeResult(c.nonce, c.salt, c.iterations, kotlin.time.Instant.parse(c.expiresAt))
        }

        /** The proof's answer; `null` when it is refused (`session.INVALID_CREDENTIALS`). */
        suspend fun login(userName: String, proof: String, nonce: String): SignedIn? = try {
            actions.run(SignIn(SignIn.Credentials(userName, proof, nonce))).signedIn
        } catch (refused: ApiException) {
            if (refused.error != SessionStructs.Error.INVALID_CREDENTIALS) throw refused
            null
        }

        /** The whole sign-in, the server's signature checked. */
        suspend fun login(userName: String, password: String): SignedIn? {
            val challenge = challenge(userName)
            val response = Scram(JceCryptoProvider()).respond(userName, password, challenge)
            return login(userName, response.proof, challenge.nonce)?.also {
                assertTrue(response.serverIsAuthentic(it.serverSignature!!), "the server proves it holds the verifier")
            }
        }
    }

    private fun client() = Client()

    @Test
    fun theUserSignsIn_andTheServerProvesItHoldsTheVerifier(): Unit = runBlocking {
        val result = assertNotNull(client().login("jdoe", "jdoe"))
        assertTrue(result.serverSignature!!.isNotEmpty())
    }

    @Test
    fun aWrongPassword_isRefused(): Unit = runBlocking {
        assertNull(client().login("jdoe", "not-the-password"))
    }

    @Test
    fun anUnknownUser_getsAChallengeLikeAKnownOne(): Unit = runBlocking {
        val ghost = client().challenge("ghost")
        assertEquals(ghost.salt, client().challenge("ghost").salt, "the same made-up salt every time")
        assertEquals(ScramVerifier.DEFAULT_ITERATIONS, ghost.iterations)
        assertNotEquals(client().challenge("jdoe").salt, ghost.salt)

        assertNull(client().login("ghost", "anything"), "refused like a wrong password")
    }

    @Test
    fun aNameWrittenAnotherWay_tellsNothingAboutWhoExists(): Unit = runBlocking {
        // the made-up salt comes from the name exactly as the user is looked up by: were one normalised and not the
        // other, a space added would change the salt of a user that exists and not of one that does not (or the reverse)
        fun salt(name: String) = runBlocking { client().challenge(name).salt }
        assertEquals(salt("ghost") == salt("ghost "), salt("jdoe") == salt("jdoe "))
        assertEquals(salt("ghost") == salt("Ghost"), salt("jdoe") == salt("Jdoe"))
    }

    @Test
    fun aLoginTypedAnotherWay_isTheSameLogin_toTheChallenge(): Unit = runBlocking {
        // asked of the service itself: the challenge action counts the requests of one address
        val server = AuthenticationService.BEAN.get()
        val jdoe = server.challenge("jdoe").salt
        val ghost = server.challenge("ghost").salt
        // the user's own salt, however the login is typed — and an unknown name behaves the same
        assertEquals(jdoe, server.challenge("Jdoe").salt)
        assertEquals(jdoe, server.challenge("  JDOE ").salt)
        assertEquals(ghost, server.challenge("Ghost").salt)
        assertEquals(ghost, server.challenge("  GHOST ").salt)
        assertNotEquals(jdoe, ghost)
    }

    @Test
    fun aLoginTypedAnotherWay_signsInAsTheSameUser(): Unit = runBlocking {
        for (typed in listOf("Jdoe", " jdoe ", "JDOE")) {
            val result = assertNotNull(client().login(typed, "jdoe"), typed)
            assertTrue(result.serverSignature!!.isNotEmpty())
            // the session is the user's, and carries the login as it is stored, not as it was typed
            val session = assertNotNull(AuthenticationService.BEAN.get().resolveToken(result.accessToken))
            assertEquals(DBReset.JOHN_DOE_ID, session.userId)
            assertEquals("jdoe", session.userName)
        }
        assertNull(client().login("Jdoe", "Jdoe"), "the password is still compared as typed")
    }

    @Test
    fun aChallengeForALogin_isGoodForTheSameLoginTypedAnotherWay_andForNoOther(): Unit = runBlocking {
        val server = AuthenticationService.BEAN.get()
        val scram = Scram(JceCryptoProvider())

        val challenge = server.challenge("Jdoe ")
        val signedIn = server.login(
            userName = "jdoe",
            proof = scram.respond("jdoe", "jdoe", challenge).proof,
            nonce = challenge.nonce,
        )
        assertNotNull(signedIn, "the nonce is the user's, however the login is typed")

        val another = server.challenge("Jdoe ")
        val jroe = server.challenge("jroe")
        val stolen = scram.respond("jroe", "jroe", ChallengeResult(another.nonce, jroe.salt, jroe.iterations, jroe.expiresAt))
        val refused = server.login(
            userName = "jroe",
            proof = stolen.proof,
            nonce = another.nonce,
        )
        assertNull(refused)
    }

    @Test
    fun aSignInProvedWithAPasswordThatChangedMeanwhile_makesNoSession() {
        val server = AuthenticationService.BEAN.get()
        val dsl = StoreDSLContext.BEAN.get()
        val challenge = runBlocking { server.challenge("jdoe") }
        val proof = Scram(JceCryptoProvider()).respond("jdoe", "jdoe", challenge).proof

        // the password changes after the proof was checked and before the session is stored: the change ended the
        // sessions it found, and this one was not there yet
        var changed = false
        val configuration = dsl.configuration()
        val before = configuration.executeListenerProviders()
        configuration.set(*before, org.jooq.impl.DefaultExecuteListenerProvider(object : org.jooq.ExecuteListener {
            override fun executeStart(ctx: org.jooq.ExecuteContext) {
                if (!changed && ctx.query() is org.jooq.Insert<*> && ctx.query().toString().contains("EN_USER_SESSION", ignoreCase = true)) {
                    changed = true
                    dsl.update(EN_USER).set(EN_USER.PASSWORD, PasswordVerifiers.fromPassword("another")).where(EN_USER.ID.eq(DBReset.JOHN_DOE_ID)).execute()
                }
            }
        }))
        val signedIn = try {
            runBlocking {
                server.login(
                    userName = "jdoe",
                    proof = proof,
                    nonce = challenge.nonce,
                )
            }
        } finally {
            configuration.set(*before)
        }

        assertTrue(changed)
        assertNull(signedIn, "signed in with what the password no longer is, so not signed in")
        assertEquals(0, dsl.fetchCount(EN_USER_SESSION, EN_USER_SESSION.USERID.eq(DBReset.JOHN_DOE_ID)))
    }

    @Test
    fun aNameTooLongToBeAnyUsers_getsAChallengeLikeAnyOther_andIsRefused(): Unit = runBlocking {
        // its key does not fit where a challenge keeps whom it is for: it failed there, unlike any other unknown name
        val name = "n".repeat(101)
        val challenge = client().challenge(name)
        assertEquals(ScramVerifier.DEFAULT_ITERATIONS, challenge.iterations)
        assertNull(client().login(name, "anything"))
    }

    @Test
    fun aNonce_isForTheUserItWasMadeFor_andForOneAttempt(): Unit = runBlocking {
        val auth = client()
        val jdoe = auth.challenge("jdoe")
        val jroesNonce = auth.challenge("jroe").nonce
        val scram = Scram(JceCryptoProvider())

        // jdoe's right proof, over a nonce made for someone else
        val stolen = scram.respond("jdoe", "jdoe", ChallengeResult(jroesNonce, jdoe.salt, jdoe.iterations, jdoe.expiresAt))
        assertNull(auth.login("jdoe", stolen.proof, jroesNonce))

        // the right proof over the right nonce: once
        val proof = scram.respond("jdoe", "jdoe", jdoe).proof
        assertNotNull(auth.login("jdoe", proof, jdoe.nonce))
        assertNull(auth.login("jdoe", proof, jdoe.nonce), "a nonce is used up")
    }

    @Test
    fun aChallengeAnsweredByOneInstance_isTakenByAnother_once(): Unit = runBlocking {
        // two backend instances on the same database: the nonce is there, not in one instance's memory
        val instanceA = AuthenticationService.BEAN.get()
        val instanceB = AuthenticationServiceImpl(authSettings("scram-login-secret-0123456789-0123", NeverScheduled))
        val challenge = instanceA.challenge("jdoe")
        val proof = Scram(JceCryptoProvider()).respond("jdoe", "jdoe", challenge).proof

        val signedIn = instanceB.login(
            userName = "jdoe",
            proof = proof,
            nonce = challenge.nonce,
        )
        assertNotNull(signedIn, "the other instance knows the nonce")

        val again = instanceA.login(
            userName = "jdoe",
            proof = proof,
            nonce = challenge.nonce,
        )
        assertNull(again, "and it was used up for both")
    }

    @Test
    fun manyFailuresOnOneUser_makeItWait_evenWithTheRightPassword(): Unit = runBlocking {
        repeat(6) { assertNull(client().login("jroe", "wrong-$it")) }
        val e = assertFailsWith<ApiException> { client().login("jroe", "jroe") }
        assertEquals(Api.Error.TOO_MANY_REQUESTS, e.error)
        assertNotNull(e.params["seconds"], "with the seconds to wait")
    }

    @Test
    fun theRefusalOfAWrongPassword_isTyped() {
        assertEquals(
            Api.Error.SESSION_EXPIRED,
            assertFailsWith<ApiException> { env.loginAs("jdoe", "not-the-password") }.error,
        )
    }
}

/**
 * The same limit when the presenters run on the server (the remote React view): the session's actions run in the
 * same process, with no client address.
 */
class InProcessLoginThrottleTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-in-process-login")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    @Test
    fun theSignIn_inTheServersProcess_isThrottledToo(): Unit = runBlocking {
        CryptoProvider.BEAN.set(JceCryptoProvider())
        val previous = AuthenticationService.BEAN.getOrNull()
        AuthenticationService.BEAN.set(AuthenticationServiceImpl(authSettings("in-process-secret-0123456789-0123", NeverScheduled)))
        try {
            val session = UserSession { LocalActionRunner(StoreApiImpls.REGISTRY.get()!!.invoker()) }
            assertNotNull(session.signIn(userName = "jdoe", password = "jdoe"))
            repeat(6) {
                val wrong = assertFailsWith<ApiException> { session.signIn(userName = "jdoe", password = "wrong-$it") }
                assertEquals(SessionStructs.Error.INVALID_CREDENTIALS, wrong.error)
            }
            val e = assertFailsWith<ApiException> { session.signIn(userName = "jdoe", password = "jdoe") }
            assertEquals(Api.Error.TOO_MANY_REQUESTS, e.error)
            assertNotNull(e.params["seconds"])
        } finally {
            AuthenticationService.BEAN.set(previous)
        }
    }

    @Test
    fun aSignInServiceNotTheFrameworks_isRefusedBeforeASessionOpens(): Unit = runBlocking {
        // who a session is for comes from the users of the framework's service: without it, no session is left behind
        CryptoProvider.BEAN.set(JceCryptoProvider())
        val previous = AuthenticationService.BEAN.get()
        val dsl = StoreDSLContext.BEAN.get()
        val sessionsBefore = dsl.fetchCount(EN_USER_SESSION)
        AuthenticationService.BEAN.set(object : AuthenticationService by previous {})
        try {
            val session = UserSession { LocalActionRunner(StoreApiImpls.REGISTRY.get()!!.invoker()) }
            assertFails { session.signIn(userName = "jdoe", password = "jdoe") }
            assertEquals(sessionsBefore, dsl.fetchCount(EN_USER_SESSION), "no session opened and not handed out")
        } finally {
            AuthenticationService.BEAN.set(previous)
        }
    }

    @Test
    fun theSignIns_inTheServersProcess_countAgainstTheAddressOfTheClient(): Unit = runBlocking {
        CryptoProvider.BEAN.set(JceCryptoProvider())
        val previous = AuthenticationService.BEAN.getOrNull()
        val limitBefore = StoreConfig.authRequestsPerMinute
        AuthenticationService.BEAN.set(AuthenticationServiceImpl(authSettings("in-process-secret-0123456789-0123", NeverScheduled)))
        StoreConfig.Internals.setAuthRequestsPerMinute(3)
        try {
            // the limit counts per clock minute: the count must not straddle one
            val second = java.time.LocalTime.now().second
            if (second >= 55) Thread.sleep((61L - second) * 1000)

            // a remote view's actions, which give its socket's client address
            fun from(address: String?) = LocalActionRunner(StoreApiImpls.REGISTRY.get()!!.invoker(), clientAddress = { address })
            val client = from("198.51.100.77")
            repeat(3) { client.run(SignInChallenge("jdoe")) }
            val e = assertFailsWith<ApiException> { client.run(SignInChallenge("jdoe")) }
            assertEquals(Api.Error.TOO_MANY_REQUESTS, e.error)

            // another client is counted apart, and an application with no client elsewhere is not counted
            from("198.51.100.78").run(SignInChallenge("jdoe"))
            val noAddress = from(null)
            repeat(5) { noAddress.run(SignInChallenge("jdoe")) }
        } finally {
            StoreConfig.Internals.setAuthRequestsPerMinute(limitBefore)
            AuthenticationService.BEAN.set(previous)
        }
    }
}
