package br.com.wdc.store.test.security

import br.com.wdc.framework.commons.storage.InMemoryClientStorage
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import br.com.wdc.store.presentation.StorageKeys
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorSigninSessionEnded
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomePresenter
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.StoreApplicationMock
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * A client's side of a session's life, over HTTP: a renewal replaces the refresh token; a renewal the server refuses
 * loses the session; signing out ends it on the server.
 */
class RestSessionLifecycleTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-session-lifecycle")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    /** The server's own service: it renews and ends sessions. */
    private val server: AuthenticationService get() = AuthenticationService.BEAN.get()

    @AfterEach
    fun signOut() = env.logout()

    @Test
    fun aRenewal_replacesTheRefreshToken(): Unit = runBlocking {
        env.loginAs("jdoe")
        val client = env.session!!
        val oldRefreshToken = client.refreshToken!!

        assertTrue(client.renew(client.accessToken!!))

        assertNotEquals(oldRefreshToken, client.refreshToken)
        assertNull(server.refresh(oldRefreshToken), "the old refresh token no longer works")
    }

    @Test
    fun aRenewalTheServerRefuses_losesTheSession(): Unit = runBlocking {
        env.loginAs("jdoe")
        val client = env.session!!
        server.logout(client.refreshToken!!)

        assertEquals(false, client.renew(client.accessToken!!))

        assertNull(client.accessToken, "the client forgot the session")
        assertNull(client.refreshToken)
    }

    @Test
    fun signingOut_endsTheSessionOnTheServer() {
        env.loginAs("jdoe")
        val client = env.session!!
        val refreshToken = client.refreshToken!!

        runBlocking { client.logout() }

        assertNull(client.accessToken)
        assertNull(runBlocking { server.refresh(refreshToken) }, "the server no longer renews it")
    }
}

/**
 * The application's side, its actions run for the user its session's access token names: it keeps the token of the
 * sign-in for the next run; an action refused for its token renews the session and goes on; when the session is lost,
 * the user goes to the login, told why, with the saved cart kept for after signing in.
 */
class AppSessionLifecycleTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-app-session", jwtSecret = "app-session-secret-0123456789-0123456")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val sessionStore = InMemoryClientStorage()
    private val persistentStore = InMemoryClientStorage()
    private val app = StoreApplicationMock(sessionStore, persistentStore)
    private val server: AuthenticationService get() = AuthenticationService.BEAN.get()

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

    /** Waits for the navigation the application started on its own. */
    private suspend fun untilTheLogin(): LoginViewMock = withTimeout(5_000) {
        while (app.getRootView()?.contentView !is LoginViewMock) delay(10)
        LoginViewMock.cast(app.getRootView()!!.contentView)
    }

    private fun storedRefreshToken() = StoreDSLContext.BEAN.get().select(EN_USER_SESSION.REFRESH_TOKEN).from(EN_USER_SESSION)
        .where(EN_USER_SESSION.USERID.eq(DBReset.JOHN_DOE_ID)).fetchOne()?.value1()

    private fun sessionsOfJdoe() =
        StoreDSLContext.BEAN.get().fetchCount(EN_USER_SESSION, EN_USER_SESSION.USERID.eq(DBReset.JOHN_DOE_ID))

    @Test
    fun signingIn_opensASession_andKeepsItsTokenForTheNextRun(): Unit = runBlocking {
        signIn()
        assertTrue(app.session.isOpen)
        assertNotNull(persistentStore.get(StorageKeys.AUTH_TOKEN))
        assertEquals(1, sessionsOfJdoe())
    }

    @Test
    fun anActionRefusedForItsToken_renewsTheSession_andGoesOn(): Unit = runBlocking {
        val home = signIn()
        val before = storedRefreshToken()
        // the next action is refused as if its token had expired, the server's answer for one: the app's runner renews
        // the session and runs it again (a renewal in the same second may give the same access token: the refusal is
        // counted, not told by the token)
        var refusals = 0
        app.runner = app.runnerFor(
            StoreApiImpls.invokerOf(
                StoreApiImpls.registry { token -> if (refusals++ == 0) null else server.resolveToken(token) },
            ),
        )

        withTimeout(5_000) { home.getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID) }

        assertEquals(2, refusals, "refused once, and run again")
        assertEquals(1, sessionsOfJdoe(), "the same session")
        assertNotEquals(before, storedRefreshToken(), "renewed")
        ProductViewMock.cast(home.contentView)
        assertNotNull(app.subject)
    }

    @Test
    fun aRenewalTheRunnerMakes_givesTheUserTheRolesTheyHaveNow(): Unit = runBlocking {
        val home = signIn()
        assertEquals(setOf("CUSTOMER"), app.subject!!.roles)
        // changed behind the repository's back: the session goes on, and its renewal reads the user again
        StoreDSLContext.BEAN.get().update(EN_USER).set(EN_USER.ROLES, "MANAGER").where(EN_USER.ID.eq(DBReset.JOHN_DOE_ID)).execute()
        var refusals = 0
        app.runner = app.runnerFor(
            StoreApiImpls.invokerOf(
                StoreApiImpls.registry { token -> if (refusals++ == 0) null else server.resolveToken(token) },
            ),
        )

        withTimeout(5_000) { home.getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID) }

        assertEquals(setOf("MANAGER"), app.subject!!.roles, "the screens offer what the user may do now")
    }

    @Test
    fun aLostSession_takesTheUserToTheLogin_toldWhy_keepingTheSavedCart_andTheApplicationGoesOnWorking(): Unit = runBlocking {
        val home = signIn()
        sessionStore.set(StorageKeys.CART, "the saved cart")
        // the user's sessions are ended (a new password, say): the next action is refused, and so is the renewal
        server.endSessionsOf(DBReset.JOHN_DOE_ID)

        withTimeout(5_000) { home.getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID) }

        val login = untilTheLogin()
        withTimeout(5_000) { while (login.scope.error?.message != Message.errorSigninSessionEnded()) delay(10) }
        assertNull(app.subject)
        assertTrue(!app.session.isOpen)
        assertNull(persistentStore.get(StorageKeys.AUTH_TOKEN))
        assertEquals("the saved cart", sessionStore.get(StorageKeys.CART))
        assertNull(app.rootScope.errorMessage, "no unexpected-error alert")

        // nothing is left waiting: the user signs in again
        withTimeout(5_000) { signIn() }
        assertNotNull(app.subject)
    }

    @Test
    fun aRefusalThatArrivesAfterTheRelease_doesNothing(): Unit = runBlocking {
        val home = signIn()
        val token = persistentStore.get(StorageKeys.AUTH_TOKEN)
        val asked = CompletableDeferred<Unit>()
        val released = CompletableDeferred<Unit>()
        // the token is refused as one the server no longer knows, once the app was released
        app.runner = app.runnerFor(
            StoreApiImpls.invokerOf(
                StoreApiImpls.registry {
                    asked.complete(Unit)
                    runBlocking { released.await() }
                    null
                },
            ),
        )
        val pending = launch(Dispatchers.Default) {
            runCatching { home.getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID) }
        }
        withTimeout(5_000) { asked.await() }
        val before = app.navigationsStarted
        app.release()
        released.complete(Unit)
        withTimeout(5_000) { pending.join() }
        delay(100)

        assertEquals(before, app.navigationsStarted, "no way to the login")
        assertEquals(token, persistentStore.get(StorageKeys.AUTH_TOKEN), "the persistent sign-in stays, for the next run")
    }

    @Test
    fun signingOut_endsTheSessionOnTheServer_andForgetsEverything(): Unit = runBlocking {
        val home = signIn()

        home.scope.onExit()
        app.answer(true)

        assertEquals(0, sessionsOfJdoe())
        assertNull(app.subject)
        assertTrue(!app.session.isOpen)
        assertNull(persistentStore.get(StorageKeys.AUTH_TOKEN))
        LoginViewMock.cast(app.getRootView()!!.contentView)
    }
}
