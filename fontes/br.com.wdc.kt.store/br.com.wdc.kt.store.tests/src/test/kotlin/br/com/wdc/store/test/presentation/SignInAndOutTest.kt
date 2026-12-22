package br.com.wdc.store.test.presentation

import br.com.wdc.store.domain.security.IntentSignKeys
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.storage.InMemoryClientStorage
import br.com.wdc.framework.domain.exception.OfflineException
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.framework.domain.security.ChallengeResult
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorConnection
import br.com.wdc.store.presentation.i18n.errorDatabaseOffline
import br.com.wdc.store.presentation.i18n.errorSigninSessionEnded
import br.com.wdc.store.presentation.i18n.errorSigninTooManySeconds
import br.com.wdc.store.presentation.i18n.errorUnexpectedWithCause
import br.com.wdc.store.presentation.i18n.errorSigninUnrecognized
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomePresenter
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.StoreApplicationMock
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** Entering and leaving: what the login tells the user when it does not let them in, and what leaving takes away. */
class SignInAndOutTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-sign-in-out")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    /** The sign-in when the users cannot be read: the challenge fails the way the test says. */
    private class UnreadableUsers(
        private val real: AuthenticationService,
        private val failure: () -> Throwable,
    ) : AuthenticationService by real, IntentSignKeys by (real as IntentSignKeys) {
        override suspend fun challenge(userName: String): ChallengeResult = throw failure()
    }

    private val sessionStore = InMemoryClientStorage()
    private val persistentStore = InMemoryClientStorage()
    private val apps = ArrayList<StoreApplicationMock>()
    private val users: AuthenticationService = AuthenticationService.BEAN.get()

    @AfterEach
    fun tearDown() {
        AuthenticationService.BEAN.set(users)
        apps.forEach { it.release() }
    }

    private fun newApp() = StoreApplicationMock(sessionStore, persistentStore).also { apps += it }

    private fun login(app: StoreApplicationMock) = LoginViewMock.cast(app.getRootView()!!.contentView).scope

    private fun home(app: StoreApplicationMock) = RestrictedViewMock.cast(app.getRootView()!!.contentView)

    private suspend fun enter(app: StoreApplicationMock, user: String, password: String) {
        val login = login(app)
        login.userName = user
        login.onEnter(login.userName, password)
    }

    @Test
    fun aWrongPassword_orAnUnknownUser_isToldTheSameWay_andNobodyIsSignedIn() {
        runBlocking {
            val app = newApp()
            LoginKeys(app).flip()
            assertNull(login(app).error)

            for ((user, password) in listOf("admin" to "not-the-password", "nobody" to "nobody", "" to "")) {
                login(app).error = null

                enter(app, user, password)

                assertEquals(1, login(app).error?.code, user)
                assertEquals(Message.errorSigninUnrecognized(), login(app).error?.message, user)
                assertFalse(login(app).loading, "the attempt ended")
                assertNull(app.subject)
                assertNull(persistentStore.get(StoreApplication.AUTH_TOKEN_KEY))
            }
        }
    }

    @Test
    fun whenTheUsersCannotBeRead_theLoginSaysWhatKindOfFailureItWas() {
        runBlocking {
            val app = newApp()
            LoginKeys(app).flip()

            AuthenticationService.BEAN.set(UnreadableUsers(users) { OfflineException(IllegalStateException("database is down")) })
            enter(app, "admin", "admin")

            assertEquals(4, login(app).error?.code)
            assertEquals(Message.errorDatabaseOffline(), login(app).error?.message)
            assertFalse(login(app).loading)
            assertNull(app.subject)

            AuthenticationService.BEAN.set(UnreadableUsers(users) { IllegalStateException("connection reset") })
            enter(app, "admin", "admin")

            assertEquals(5, login(app).error?.code)
            assertEquals(Message.errorConnection(), login(app).error?.message)
            assertFalse(login(app).loading)
            assertNull(app.subject)
            assertNull(app.rootScope.errorMessage, "the login tells it: no alert of an unexpected error besides")

            // and once they can be read again, the same screen lets the user in
            AuthenticationService.BEAN.set(users)
            enter(app, "admin", "admin")

            assertEquals(DBReset.ADMIN_ID, app.subject!!.id)
            home(app)
        }
    }

    @Test
    fun theLogin_saysTheSessionExpired_onlyWhenThatIsWhyTheUserIsBack() {
        runBlocking {
            val app = newApp()
            LoginKeys(app).apply { sessionExpired = true }.flip()

            assertEquals(9, login(app).error?.code)
            assertEquals(Message.errorSigninSessionEnded(), login(app).error?.message)

            val another = newApp()
            LoginKeys(another).flip()

            assertNull(login(another).error)
        }
    }

    @Test
    fun signingOut_leavesNothingOfTheUser_andTheNextOneStartsWithAnEmptyCart() {
        runBlocking {
            val app = newApp()
            LoginKeys(app).flip()
            enter(app, "admin", "admin")
            val adminsName = home(app).scope.nickName
            assertNotNull(adminsName)
            home(app).getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID)
            ProductViewMock.cast(home(app).contentView).scope.onAddToCart(2)
            assertEquals(2, home(app).scope.cartItemCount)
            assertNotNull(sessionStore.get(HomePresenter.CART_KEY))

            home(app).scope.onExit()
            app.answer(true)

            assertNull(login(app).error, "signing out is no failure")
            assertNull(app.subject)
            assertNull(app.cart, "the cart went with the home")
            assertNull(persistentStore.get(StoreApplication.AUTH_TOKEN_KEY))
            assertNull(sessionStore.get(HomePresenter.CART_KEY))

            enter(app, "jdoe", "jdoe")

            assertEquals(DBReset.JOHN_DOE_ID, app.subject!!.id)
            assertEquals(app.subject!!.nickName, home(app).scope.nickName)
            assertNotEquals(adminsName, home(app).scope.nickName)
            assertEquals(0, home(app).scope.cartItemCount)
            assertEquals(0, app.cart!!.getSize())
            assertNull(home(app).contentView)
        }
    }

    @Test
    fun aCallRefusedBecauseTheSessionWasLost_raisesNoAlert_anyOtherFailureDoes() {
        runBlocking {
            val app = newApp()
            val log = Log.getLogger("SignInAndOutTest")
            LoginKeys(app).flip()

            // nobody signed in anymore: the user is already on the way to the login
            app.alertUnexpectedError(log, "Unexpected error", UnauthenticatedException("HTTP 401"))
            assertNull(app.rootScope.errorMessage)

            enter(app, "admin", "admin")
            app.alertUnexpectedError(log, "Unexpected error", UnauthenticatedException("HTTP 401"))
            assertEquals(Message.errorUnexpectedWithCause(cause = "HTTP 401"), app.rootScope.errorMessage)
        }
    }

    @Test
    fun aKeptTokenThatIsNoLongerGood_startsAtTheLogin_andIsForgotten() {
        runBlocking {
            persistentStore.set(StoreApplication.AUTH_TOKEN_KEY, "not.a.token")
            val app = newApp()
            HomeKeys(app).flip()

            login(app)
            assertNull(app.subject)
            assertNull(persistentStore.get(StoreApplication.AUTH_TOKEN_KEY))
        }
    }

    @Test
    fun theTokenOfTheLastSignIn_signsTheUserInAgain_asTheUserIsNow() {
        runBlocking {
            val first = newApp()
            LoginKeys(first).flip()
            enter(first, "jdoe", "jdoe")
            assertNotNull(persistentStore.get(StoreApplication.AUTH_TOKEN_KEY), "the sign-in leaves a token for the next run")

            // the next run: nothing asked, a new session for the same user
            val second = newApp()
            HomeKeys(second).flip()

            assertEquals(DBReset.JOHN_DOE_ID, second.subject!!.id)
            assertEquals("John Doe", home(second).scope.nickName)
            assertTrue(second.session.isOpen)
            assertNotEquals(first.session.accessToken, second.session.accessToken)
        }
    }
}
