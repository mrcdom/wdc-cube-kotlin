package br.com.wdc.store.test.presentation

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.framework.commons.storage.InMemoryClientStorage
import br.com.wdc.framework.domain.exception.OfflineException
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.presentation.StorageKeys
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorSigninSessionEnded
import br.com.wdc.store.presentation.i18n.errorUnexpectedWithCause
import br.com.wdc.store.presentation.presenter.RootKeys
import br.com.wdc.store.presentation.presenter.hasApiError
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomePresenter
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.StoreApplicationMock
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * What a failure leaves of the application: whatever fails in a navigation — a screen that cannot open, a saved cart
 * that cannot be read, a coroutine nobody guarded — the user is told, and the application goes on answering.
 */
class FailedNavigationsTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-failed-navigations")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    /** A session whose saved cart cannot be read the next [failures] times. */
    private class FlakyCart(private val real: ClientStorage, var failures: Int) : ClientStorage by real {
        override fun get(key: String): String? {
            if (key == StorageKeys.CART && failures > 0) {
                failures--
                throw IllegalStateException("the saved cart cannot be read")
            }
            return real.get(key)
        }
    }

    private val sessionStore = InMemoryClientStorage()
    private val persistentStore = InMemoryClientStorage()
    private val apps = ArrayList<StoreApplicationMock>()
    private val products: ProductRepository = ProductRepository.BEAN.get()

    @AfterEach
    fun tearDown() {
        ProductRepository.BEAN.set(products)
        apps.forEach { it.release() }
    }

    private fun newApp(storage: ClientStorage = sessionStore) = StoreApplicationMock(storage, persistentStore).also { apps += it }

    private fun home(app: StoreApplicationMock) = RestrictedViewMock.cast(app.getRootView()!!.contentView)

    private suspend fun enter(app: StoreApplicationMock) {
        LoginKeys(app).flip()
        val login = LoginViewMock.cast(app.getRootView()!!.contentView).scope
        login.userName = "admin"
        login.onEnter(login.userName, "admin")
    }

    @Test
    fun whenTheHomeFailsToOpenRightAfterSigningIn_theSignInIsUndone_andEnteringAgainGetsToTheHome() {
        runBlocking {
            val app = newApp(
                FlakyCart(
                    real = sessionStore,
                    failures = 1,
                ),
            )

            // the navigation to the home fails and is undone: no guard runs on the way back, the login stays, the
            // sign-in is undone with it, and the login says why
            withTimeout(5_000) { enter(app) }
            val login = LoginViewMock.cast(app.getRootView()!!.contentView).scope
            assertEquals(8, login.error?.code)
            assertEquals(false, login.loading)
            assertNull(app.subject, "nobody is left signed in on the login")
            assertNull(persistentStore.get(StorageKeys.AUTH_TOKEN), "nor kept for the next run")

            // nothing is left waiting: entering again gets to the home
            withTimeout(5_000) { login.onEnter(login.userName, "admin") }
            assertNotNull(home(app).scope.productsPanel, "the home opened on the second try")
            withTimeout(5_000) { home(app).getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID) }
            assertEquals(DBReset.WILSON_BALL_ID, ProductViewMock.cast(home(app).contentView).scope.product!!.id)
        }
    }

    @Test
    fun whenTheHomeKeepsFailing_theLoginSaysSo_andNothingIsLeftWaiting() {
        runBlocking {
            val storage = FlakyCart(
                real = sessionStore,
                failures = Int.MAX_VALUE,
            )
            val app = newApp(storage)

            withTimeout(5_000) { enter(app) }

            val login = LoginViewMock.cast(app.getRootView()!!.contentView).scope
            assertEquals(8, login.error?.code)
            assertNull(app.subject)

            storage.failures = 0
            withTimeout(5_000) { login.onEnter(login.userName, "admin") }
            assertNotNull(home(app).scope.productsPanel)
        }
    }

    @Test
    fun aSavedCartWhoseProductsCannotBeRead_doesNotKeepTheUserOutOfTheHome() {
        runBlocking {
            val first = newApp()
            enter(first)
            home(first).getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID)
            ProductViewMock.cast(home(first).contentView).scope.onAddToCart(2)
            assertNotNull(sessionStore.get(StorageKeys.CART))

            // the application starts again (a page reload, the app reopened) with the database out of reach
            ProductRepository.BEAN.set(object : ProductRepository by products {
                override suspend fun fetchById(id: Long, projection: Product?): Product? = throw OfflineException(null)
            })
            val reopened = newApp()

            RootKeys(reopened).flip()

            assertEquals(0, home(reopened).scope.cartItemCount)
            assertNotNull(sessionStore.get(StorageKeys.CART), "the saved cart stays for when it can be read")
        }
    }

    @Test
    fun aSavedCartReadWithAnExpiredSession_signsTheUserOut_insteadOfOpeningTheHome() {
        runBlocking {
            val first = newApp()
            enter(first)
            home(first).getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID)
            ProductViewMock.cast(home(first).contentView).scope.onAddToCart(2)

            // the application starts again, and the session ended meanwhile: reading the cart's products says so
            ProductRepository.BEAN.set(object : ProductRepository by products {
                override suspend fun fetchById(id: Long, projection: Product?): Product? =
                    throw UnauthenticatedException("the session ended")
            })
            val reopened = newApp()

            // as the application starts its first navigation: it fails, so the Home is never shown; the sign-out goes to
            // the sign-in in a navigation of its own
            var failure: Throwable? = null
            reopened.launchNavigation {
                try {
                    RootKeys(reopened).flip()
                } catch (caught: Throwable) {
                    failure = caught
                    throw caught
                }
            }.join()
            assertTrue(failure?.hasApiError(Api.Error.SESSION_EXPIRED) == true, "the Home's navigation fails: $failure")
            withTimeout(5_000) { while (reopened.getRootView()?.contentView !is LoginViewMock) delay(10) }

            val login = LoginViewMock.cast(reopened.getRootView()!!.contentView).scope
            assertEquals(Message.errorSigninSessionEnded(), login.error?.message, "the sign-in, with the session's notice")
            assertNull(reopened.subject)
        }
    }

    @Test
    fun aNavigationTheApplicationStartsOnItsOwn_thatFails_isToldToTheUser_andTheNextOneStillRuns() {
        runBlocking {
            val app = newApp()
            enter(app)

            // an address of a receipt that does not exist, as the browser's history could bring
            app.launchNavigation { app.flip("receipt?rc-id=999999") }.join()

            assertNotNull(app.rootScope.errorMessage)
            app.rootScope.errorMessage = null

            // an Error is told too, not swallowed
            app.launchNavigation { throw NotImplementedError("not there yet") }.join()

            assertEquals(Message.errorUnexpectedWithCause(cause = "not there yet"), app.rootScope.errorMessage)
            app.rootScope.errorMessage = null

            var ran = false
            app.launchNavigation { ran = true }.join()
            assertTrue(ran)
            assertNull(app.rootScope.errorMessage)
        }
    }

    @Test
    fun aCoroutineOfThePresentersThatFailsUnguarded_isToldToTheUser_andDoesNotStopTheOthers() {
        runBlocking {
            val app = newApp()
            enter(app)

            app.presenterScope.launch { app.flip("receipt?rc-id=999999") }.join()

            assertNotNull(app.rootScope.errorMessage, "the failure nobody caught is the unexpected-error alert")

            var ran = false
            val next = app.presenterScope.launch { ran = true }
            next.join()
            assertTrue(ran, "the presenters' scope is still alive")
            assertFalse(next.isCancelled)
        }
    }
}
