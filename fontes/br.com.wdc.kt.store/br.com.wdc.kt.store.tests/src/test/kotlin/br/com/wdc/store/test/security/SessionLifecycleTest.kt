package br.com.wdc.store.test.security

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.storage.JvmSessionStorage
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorSessionExpired
import br.com.wdc.store.presentation.presenter.RootPresenter
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomePresenter
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.RootPresenterMock
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * A REST client's side of a session's life, on the repositories' calls: a renewal replaces the refresh token; a
 * renewal the server refuses loses the session; signing out ends it on the server.
 */
class RestSessionLifecycleTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-session-lifecycle", jwtSecret = "session-lifecycle-secret-0123456789-01")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    /** The server's own service: it renews and ends sessions. */
    private val server: AuthenticationService get() = AuthenticationService.BEAN.get()

    @AfterEach
    fun signOut() = env.logout()

    /** Makes the next call present an access token the server does not accept: the effect of an expired one. */
    private fun expireAccessToken() {
        val client = env.session!!
        var stale = true
        val renew = env.transport.refreshHandler!!
        env.transport.accessTokenSupplier = { if (stale) "expired.access.token" else client.accessToken }
        env.transport.refreshHandler = { renew(client.accessToken!!).also { if (it) stale = false } }
    }

    @Test
    fun aRenewal_replacesTheRefreshToken(): Unit = runBlocking {
        env.loginAs("fulano")
        val client = env.session!!
        val oldRefreshToken = client.refreshToken!!

        expireAccessToken()
        assertEquals(4, env.productRepo.count(ProductCriteria()))

        assertNotEquals(oldRefreshToken, client.refreshToken)
        assertNull(server.refresh(oldRefreshToken), "the old refresh token no longer works")
    }

    @Test
    fun aRenewalTheServerRefuses_losesTheSession(): Unit = runBlocking {
        env.loginAs("fulano")
        val client = env.session!!
        server.logout(client.refreshToken!!)

        expireAccessToken()
        assertFailsWith<UnauthenticatedException> { env.productRepo.count(ProductCriteria()) }

        assertNull(client.accessToken, "the client forgot the session")
        assertNull(client.refreshToken)
    }

    @Test
    fun signingOut_endsTheSessionOnTheServer() {
        env.loginAs("fulano")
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

    private val storage = JvmSessionStorage()
    private val app = RootPresenterMock(storage)
    private val server: AuthenticationService get() = AuthenticationService.BEAN.get()

    @AfterEach
    fun tearDown() {
        app.release()
    }

    private suspend fun signIn(): RestrictedViewMock {
        LoginKeys(app).flip()
        val login = LoginViewMock.cast(app.getRootView()!!.contentView)
        login.scope.userName = "fulano"
        login.scope.password = "fulano"
        login.scope.onEnter()
        return RestrictedViewMock.cast(app.getRootView()!!.contentView)
    }

    /** Waits for the navigation the application started on its own. */
    private suspend fun untilTheLogin(): LoginViewMock = withTimeout(5_000) {
        while (app.getRootView()?.contentView !is LoginViewMock) delay(10)
        LoginViewMock.cast(app.getRootView()!!.contentView)
    }

    private fun sessionsOfFulano() =
        StoreDSLContext.BEAN.get().fetchCount(EN_USER_SESSION, EN_USER_SESSION.USERID.eq(DBReset.FULANO_ID))

    @Test
    fun signingIn_opensASession_andKeepsItsTokenForTheNextRun(): Unit = runBlocking {
        signIn()
        assertTrue(app.session.isOpen)
        assertNotNull(storage.getString(RootPresenter.AUTH_TOKEN_KEY))
        assertEquals(1, sessionsOfFulano())
    }

    @Test
    fun anActionRefusedForItsToken_renewsTheSession_andGoesOn(): Unit = runBlocking {
        val home = signIn()
        val before = app.session.accessToken
        // the next action is refused as if its token had expired: the server's answer for one
        val real = app.actions
        var refusals = 0
        app.actions = object : ActionRunner {
            override suspend fun <O> run(action: ApiAction<O>): O {
                if (!action.contract.public && app.session.accessToken == before) {
                    refusals++
                    throw ApiException(Api.Error.SESSION_EXPIRED)
                }
                return real.run(action)
            }
        }

        withTimeout(5_000) { home.getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID) }

        assertEquals(1, refusals)
        assertNotEquals(before, app.session.accessToken, "renewed")
        ProductViewMock.cast(home.contentView)
        assertNotNull(app.subject)
    }

    @Test
    fun aLostSession_takesTheUserToTheLogin_toldWhy_keepingTheSavedCart_andTheApplicationGoesOnWorking(): Unit = runBlocking {
        val home = signIn()
        storage.set(HomePresenter.CART_KEY, "the saved cart")
        // the user's sessions are ended (a new password, say): the next action is refused, and so is the renewal
        server.endSessionsOf(DBReset.FULANO_ID)

        withTimeout(5_000) { home.getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID) }

        val login = untilTheLogin()
        withTimeout(5_000) { while (login.scope.errorMessage != Message.errorSessionExpired()) delay(10) }
        assertNull(app.subject)
        assertTrue(!app.session.isOpen)
        assertNull(storage.getString(RootPresenter.AUTH_TOKEN_KEY))
        assertEquals("the saved cart", storage.getString(HomePresenter.CART_KEY))
        assertNull(app.scope.errorMessage, "no unexpected-error alert")

        // nothing is left waiting: the user signs in again
        withTimeout(5_000) { signIn() }
        assertNotNull(app.subject)
    }

    @Test
    fun signingOut_endsTheSessionOnTheServer_andForgetsEverything(): Unit = runBlocking {
        val home = signIn()

        home.scope.onExit()

        assertEquals(0, sessionsOfFulano())
        assertNull(app.subject)
        assertTrue(!app.session.isOpen)
        assertNull(storage.getString(RootPresenter.AUTH_TOKEN_KEY))
        LoginViewMock.cast(app.getRootView()!!.contentView)
    }
}
