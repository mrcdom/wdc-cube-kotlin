package br.com.wdc.store.test.presentation

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.session.IntentKeyQuery
import br.com.wdc.store.domain.security.IntentSignKeys
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.StoreApplicationMock
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * The key a web client signs its addresses with: the Store's own action after the sign-in, which the framework's
 * session does not carry. Only a client that signs its addresses reads it, and it goes with the user.
 */
class IntentSignKeyTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-intent-key")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val apps = ArrayList<StoreApplicationMock>()

    @AfterEach
    fun tearDown() {
        apps.forEach { it.release() }
    }

    private fun newApp(signsItsAddresses: Boolean) =
        StoreApplicationMock(signsItsAddresses = signsItsAddresses).also { apps += it }

    private suspend fun signIn(app: StoreApplicationMock) {
        LoginKeys(app).flip()
        val login = LoginViewMock.cast(app.getRootView()!!.contentView).scope
        login.userName = "jdoe"
        login.onEnter("jdoe", "jdoe")
        assertNotNull(app.user, "signed in")
    }

    @Test
    fun aClientThatSignsItsAddresses_readsItsUsersKey_afterTheSignIn_andForgetsItOnTheWayOut() = runTest {
        val app = newApp(signsItsAddresses = true)

        signIn(app)

        assertEquals(IntentSignKeys.BEAN.get()!!.of(DBReset.JOHN_DOE_ID), app.intentSignKey)

        app.endSession()

        assertNull(app.intentSignKey)
    }

    @Test
    fun aClientThatSignsNone_readsNoKey() = runTest {
        val app = newApp(signsItsAddresses = false)

        signIn(app)

        assertNull(app.intentSignKey)
    }

    @Test
    fun theKey_isOnlyForASignedInCaller() = runTest {
        val anonymous = LocalActionRunner(StoreApiImpls.REGISTRY.get()!!.invoker())

        val e = assertThrows<ApiException> { runBlocking { anonymous.run(IntentKeyQuery()) } }

        assertEquals(Api.Error.SESSION_EXPIRED, e.error)
    }
}
