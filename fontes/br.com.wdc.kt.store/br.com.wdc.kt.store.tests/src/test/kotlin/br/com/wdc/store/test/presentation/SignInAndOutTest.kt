package br.com.wdc.store.test.presentation

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.storage.JvmSessionStorage
import br.com.wdc.framework.domain.exception.OfflineException
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.domain.security.ChallengeResult
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorConnectionFailed
import br.com.wdc.store.presentation.i18n.errorDatabaseOffline
import br.com.wdc.store.presentation.i18n.errorSessionExpired
import br.com.wdc.store.presentation.i18n.errorTooManySignInsSeconds
import br.com.wdc.store.presentation.i18n.errorUnexpectedWithCause
import br.com.wdc.store.presentation.i18n.errorUserOrPasswordNotRecognized
import br.com.wdc.store.presentation.presenter.RootPresenter
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomePresenter
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.RootPresenterMock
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
    ) : AuthenticationService by real {
        override suspend fun challenge(userName: String): ChallengeResult = throw failure()
    }

    private val session = JvmSessionStorage()
    private val apps = ArrayList<RootPresenterMock>()
    private val users: AuthenticationService = AuthenticationService.BEAN.get()

    @AfterEach
    fun tearDown() {
        AuthenticationService.BEAN.set(users)
        apps.forEach { it.release() }
    }

    private fun newApp() = RootPresenterMock(session).also { apps += it }

    private fun login(app: RootPresenterMock) = LoginViewMock.cast(app.getRootView()!!.contentView).scope

    private fun home(app: RootPresenterMock) = RestrictedViewMock.cast(app.getRootView()!!.contentView)

    private suspend fun enter(app: RootPresenterMock, user: String, password: String) {
        val login = login(app)
        login.userName = user
        login.password = password
        login.onEnter()
    }

    @Test
    fun aWrongPassword_orAnUnknownUser_isToldTheSameWay_andNobodyIsSignedIn() {
        runBlocking {
            val app = newApp()
            LoginKeys(app).flip()
            assertEquals(0, login(app).errorCode)

            for ((user, password) in listOf("admin" to "not-the-password", "nobody" to "nobody", "" to "")) {
                login(app).errorCode = 0
                login(app).errorMessage = null

                enter(app, user, password)

                assertEquals(1, login(app).errorCode, user)
                assertEquals(Message.errorUserOrPasswordNotRecognized(), login(app).errorMessage, user)
                assertFalse(login(app).loading, "the attempt ended")
                assertNull(app.subject)
                assertNull(session.getString(RootPresenter.SUBJECT_KEY))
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

            assertEquals(4, login(app).errorCode)
            assertEquals(Message.errorDatabaseOffline(), login(app).errorMessage)
            assertFalse(login(app).loading)
            assertNull(app.subject)

            AuthenticationService.BEAN.set(UnreadableUsers(users) { IllegalStateException("connection reset") })
            enter(app, "admin", "admin")

            assertEquals(5, login(app).errorCode)
            assertEquals(Message.errorConnectionFailed(), login(app).errorMessage)
            assertFalse(login(app).loading)
            assertNull(app.subject)
            assertNull(app.scope.errorMessage, "the login tells it: no alert of an unexpected error besides")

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

            assertEquals(7, login(app).errorCode)
            assertEquals(Message.errorSessionExpired(), login(app).errorMessage)

            val another = newApp()
            LoginKeys(another).flip()

            assertEquals(0, login(another).errorCode)
            assertNull(login(another).errorMessage)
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
            assertNotNull(session.getString(HomePresenter.CART_KEY))

            home(app).scope.onExit()

            assertEquals(0, login(app).errorCode, "signing out is no failure")
            assertNull(app.subject)
            assertNull(app.cart, "the cart went with the home")
            assertNull(session.getString(RootPresenter.SUBJECT_KEY))
            assertNull(session.getString(HomePresenter.CART_KEY))

            enter(app, "fulano", "fulano")

            assertEquals(DBReset.FULANO_ID, app.subject!!.id)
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
            assertNull(app.scope.errorMessage)

            enter(app, "admin", "admin")
            app.alertUnexpectedError(log, "Unexpected error", UnauthenticatedException("HTTP 401"))
            assertEquals(Message.errorUnexpectedWithCause(cause = "HTTP 401"), app.scope.errorMessage)
        }
    }

    @Test
    fun aSessionThatKeptNoUsableUser_startsAtTheLogin() {
        runBlocking {
            // what was kept cannot be read: it is thrown away
            session.set(RootPresenter.SUBJECT_KEY, "[1, 2")
            val first = newApp()
            HomeKeys(first).flip()

            login(first)
            assertNull(first.subject)
            assertNull(session.getString(RootPresenter.SUBJECT_KEY))

            // a user without an id is nobody
            session.set(RootPresenter.SUBJECT_KEY, """{"nickName":"Nobody"}""")
            val second = newApp()
            HomeKeys(second).flip()

            login(second)
            assertNull(second.subject)

            // and a user kept whole is signed in again, without asking
            session.set(RootPresenter.SUBJECT_KEY, """{"id":${DBReset.FULANO_ID},"nickName":"Kept Name"}""")
            val third = newApp()
            HomeKeys(third).flip()

            assertEquals("Kept Name", home(third).scope.nickName)
            assertEquals(DBReset.FULANO_ID, third.subject!!.id)
        }
    }
}

/** With the authentication service on, a user who keeps failing the sign-in is made to wait, and told so. */
class SignInThrottledTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-sign-in-throttled", jwtSecret = "sign-in-throttled-secret-0123456789-012")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val app = RootPresenterMock()

    @AfterEach
    fun tearDown() {
        app.release()
    }

    @Test
    fun afterTooManyWrongPasswords_theLoginTellsTheUserToWait_evenWithTheRightOne() {
        runBlocking {
            LoginKeys(app).flip()
            val login = LoginViewMock.cast(app.getRootView()!!.contentView).scope
            login.userName = "beotrano"

            var attempts = 0
            while (login.errorCode != 6 && attempts < 12) {
                login.password = "wrong-$attempts"
                login.onEnter()
                attempts++
                assertTrue(login.errorCode == 1 || login.errorCode == 6, "attempt $attempts: ${login.errorCode} ${login.errorMessage}")
            }

            assertEquals(6, login.errorCode, "after $attempts attempts")
            assertTrue(attempts > 5, "the first failures are free: $attempts")
            val seconds = login.errorMessage!!.args["seconds"]
            assertNotNull(seconds, "how long to wait: ${login.errorMessage}")
            assertEquals(Message.errorTooManySignInsSeconds(seconds = seconds!!), login.errorMessage)
            assertTrue(seconds.toLong() in 1..30, seconds)

            login.password = "beotrano"
            login.onEnter()

            assertEquals(6, login.errorCode, "waiting is for the user, whatever they type")
            assertNull(app.subject)
            assertFalse(login.loading)
        }
    }
}
