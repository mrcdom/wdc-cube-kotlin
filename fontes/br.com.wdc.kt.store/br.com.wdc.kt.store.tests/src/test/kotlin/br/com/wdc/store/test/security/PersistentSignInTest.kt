package br.com.wdc.store.test.security

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.commons.storage.InMemoryClientStorage
import br.com.wdc.framework.api.session.SignIn
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_PERSISTENT_LOGIN
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import br.com.wdc.framework.auth.PersistentLogins
import br.com.wdc.store.presentation.StorageKeys
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.StoreApplicationMock
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.extension.RegisterExtension
import br.com.wdc.store.persistence.StoreRepositoryBootstrap.STORE_DSL

/**
 * The persistent sign-in: a random token the client keeps between runs, which the server knows only by its digest
 * (`EN_PERSISTENT_LOGIN`). It signs the user in again on the next run; a sign-out ends it, even for a copy kept
 * elsewhere; so does a change of the user, and a token given for what the user no longer is, or expired, is refused and
 * forgotten.
 */
class PersistentSignInTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-persistent-sign-in", jwtSecret = "persistent-sign-in-secret-0123456789-01")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val sessionStore = InMemoryClientStorage()
    private val persistentStore = InMemoryClientStorage()
    private val app = StoreApplicationMock(sessionStore, persistentStore)
    private val server: AuthenticationService get() = AuthenticationService.BEAN.get()

    private fun dsl() = StoreDSLContext.BEAN.get()

    @BeforeEach
    fun noPersistentSignIns() {
        dsl().deleteFrom(EN_PERSISTENT_LOGIN).execute()
    }

    @AfterEach
    fun tearDown() {
        app.release()
    }

    private suspend fun signIn(): RestrictedViewMock {
        LoginKeys(app).flip()
        val login = LoginViewMock.cast(app.getRootView()!!.contentView)
        login.scope.userName = "jdoe"
        login.scope.onEnter(login.scope.userName, "jdoe")
        return RestrictedViewMock.cast(app.getRootView()!!.contentView)
    }

    private fun keptToken(): String = assertNotNull(persistentStore.get(StorageKeys.AUTH_TOKEN))

    private fun digestOf(token: String): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(StandardCharsets.UTF_8)))

    private fun persistentSignInsOfJdoe() = dsl().fetchCount(EN_PERSISTENT_LOGIN, EN_PERSISTENT_LOGIN.USERID.eq(DBReset.JOHN_DOE_ID))

    @Test
    fun aSignIn_keepsOnTheServerOnlyTheTokensDigest(): Unit = runBlocking {
        signIn()
        val token = keptToken()

        assertEquals(1, persistentSignInsOfJdoe())
        assertEquals(1, dsl().fetchCount(EN_PERSISTENT_LOGIN, EN_PERSISTENT_LOGIN.TOKEN_HASH.eq(digestOf(token))))
        assertEquals(0, dsl().fetchCount(EN_PERSISTENT_LOGIN, EN_PERSISTENT_LOGIN.TOKEN_HASH.eq(token)), "not the token itself")
    }

    @Test
    fun aReleasedApplication_endsItsSession_andKeepsThePersistentSignIn(): Unit = runBlocking {
        signIn()
        assertEquals(1, dsl().fetchCount(EN_USER_SESSION, EN_USER_SESSION.USERID.eq(DBReset.JOHN_DOE_ID)))
        val token = keptToken()

        // the window closed, or the activity ended: the host releases the application
        app.release()
        assertNotNull(app.releaseSignOut, "a session was open").join()

        assertEquals(0, dsl().fetchCount(EN_USER_SESSION, EN_USER_SESSION.USERID.eq(DBReset.JOHN_DOE_ID)), "the session ended")
        assertEquals(token, persistentStore.get(StorageKeys.AUTH_TOKEN), "the client keeps the persistent token")
        assertEquals(1, persistentSignInsOfJdoe(), "and the server keeps it good")

        val nextRun = StoreApplicationMock(sessionStore, persistentStore)
        try {
            nextRun.resumeSession()
            assertEquals(DBReset.JOHN_DOE_ID, nextRun.subject?.id)
        } finally {
            nextRun.release()
        }
    }

    @Test
    fun aSignInThatEndsAfterTheRelease_isSignedOutAsItEnds_withThePersistentSignInItMade(): Unit = runBlocking {
        // the window closed while the sign-in was on its way: no client is left to use its session, nor to keep the
        // persistent sign-in it made
        LoginKeys(app).flip()
        val login = LoginViewMock.cast(app.getRootView()!!.contentView)

        // the sign-in is held on its way to the server, and the application is released meanwhile
        val real = app.runner
        val onItsWay = CompletableDeferred<Unit>()
        val server = CompletableDeferred<Unit>()
        app.runner = object : ActionRunner {
            override suspend fun <O> run(action: ApiAction<O>): O {
                if (action is SignIn) {
                    onItsWay.complete(Unit)
                    server.await()
                }
                return real.run(action)
            }
        }
        val entering = launch { login.scope.onEnter("jdoe", "jdoe") }
        onItsWay.await()
        app.release()
        assertNull(app.releaseSignOut, "no session yet")
        server.complete(Unit)
        entering.join()

        assertNull(app.releaseSignOut, "the sign-in ended the session it opened itself, before it failed")
        assertNull(app.subject, "no one is signed in on the released application")
        assertNull(login.scope.error, "and the login reports no failure")
        assertEquals(0, dsl().fetchCount(EN_USER_SESSION, EN_USER_SESSION.USERID.eq(DBReset.JOHN_DOE_ID)))
        assertEquals(0, persistentSignInsOfJdoe(), "the persistent sign-in it made ends too")
        assertNull(persistentStore.get(StorageKeys.AUTH_TOKEN), "and the client keeps no token")
    }

    @Test
    fun aResumeThatEndsAfterTheRelease_isSignedOutAsItEnds_andTheClientKeepsItsToken(): Unit = runBlocking {
        signIn()
        val token = keptToken()
        app.release()
        assertNotNull(app.releaseSignOut).join()

        // the next run is released while it resumes: its session ends, and the token it resumed with stays good
        val nextRun = StoreApplicationMock(sessionStore, persistentStore)
        nextRun.release()
        nextRun.resumeSession()

        assertNull(nextRun.releaseSignOut, "the resume ended the session it opened itself, before it failed")
        assertEquals(0, dsl().fetchCount(EN_USER_SESSION, EN_USER_SESSION.USERID.eq(DBReset.JOHN_DOE_ID)))
        assertEquals(1, persistentSignInsOfJdoe(), "the persistent sign-in stays")
        assertEquals(token, persistentStore.get(StorageKeys.AUTH_TOKEN))
    }

    @Test
    fun anApplicationReleasedWithNoSession_signsNothingOut() {
        app.release()
        assertNull(app.releaseSignOut)
    }

    @Test
    fun theKeptToken_signsTheUserInAgain_onTheNextRun(): Unit = runBlocking {
        signIn()
        val nextRun = StoreApplicationMock(sessionStore, persistentStore)
        try {
            nextRun.resumeSession()
            assertEquals(DBReset.JOHN_DOE_ID, nextRun.subject?.id)
            assertEquals(true, nextRun.session.isOpen)
        } finally {
            nextRun.release()
        }
    }

    @Test
    fun signingOut_endsThePersistentSignIn_evenForACopyKeptElsewhere(): Unit = runBlocking {
        val home = signIn()
        val copy = keptToken()

        home.scope.onExit()
        app.answer(true)

        assertEquals(0, persistentSignInsOfJdoe())
        assertNull(server.loginWithPersistentToken(copy), "a copy no longer signs anyone in")
    }

    @Test
    fun aChangeOfTheUser_endsTheirPersistentSignIns(): Unit = runBlocking {
        signIn()
        val copy = keptToken()

        server.endSessionsOf(DBReset.JOHN_DOE_ID)

        assertEquals(0, persistentSignInsOfJdoe())
        assertNull(server.loginWithPersistentToken(copy))
    }

    @Test
    fun aTokenGivenForWhatTheUserNoLongerIs_isRefused_andForgotten(): Unit = runBlocking {
        signIn()
        val token = keptToken()
        // as if the password changed while the sign-in that gave it was being made
        dsl().update(EN_PERSISTENT_LOGIN).set(EN_PERSISTENT_LOGIN.STAMP, "what the user was before")
            .where(EN_PERSISTENT_LOGIN.TOKEN_HASH.eq(digestOf(token))).execute()

        assertNull(server.loginWithPersistentToken(token))
        assertEquals(0, persistentSignInsOfJdoe())
    }

    @Test
    fun anExpiredToken_isRefused_andForgotten() {
        val expired = PersistentLogins(STORE_DSL, ttl = Duration.ofSeconds(-1))
        val token = expired.create(DBReset.JOHN_DOE_ID, "stamp")

        assertNull(expired.find(token))
        assertEquals(0, persistentSignInsOfJdoe())
    }

    @Test
    fun aTokenTheServerNeverGave_signsNoOneIn(): Unit = runBlocking {
        assertNull(server.loginWithPersistentToken("made-up"))
        assertNull(server.loginWithPersistentToken(""))
    }
}
