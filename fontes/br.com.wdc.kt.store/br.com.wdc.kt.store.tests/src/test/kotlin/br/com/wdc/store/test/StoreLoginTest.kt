package br.com.wdc.store.test

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.session.SignInChallenge
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.PurchasesPanelViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.BasePresentationTest
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class StoreLoginTest : BasePresentationTest() {

    @Test
    fun testLoginFirstAccess() = runTest {
        LoginKeys(app).flip()

        val rootView = app.getRootView()!!

        val mainContent = LoginViewMock.cast(rootView.contentView)
        assertTrue(mainContent.scope.error == null, "The user should not have been validated")
    }

    @Test
    fun testLoginFailsWithUnrecognizedUserOrPassword() = runTest {
        LoginKeys(app).flip()

        val rootView = app.getRootView()!!

        var loginView = LoginViewMock.cast(rootView.contentView)
        loginView.scope.userName = "admin"
        loginView.scope.onEnter(loginView.scope.userName, "unrecognized password")

        // Check if it keeps bean login view
        loginView = LoginViewMock.cast(rootView.contentView)
        assertTrue(loginView.scope.error?.code == 1, "The user should not have been validated")
    }

    /**
     * A remote view sends the user name and the password, ciphered, with the login's event; the application deciphers
     * it, through its host.
     */
    @Test
    fun testLoginFromARemoteView() = runTest {
        LoginKeys(app).flip()

        val rootView = app.getRootView()!!
        val loginView = LoginViewMock.cast(rootView.contentView)
        val ciphered = Base64.getEncoder().encodeToString("admin".toByteArray())
        loginView.scope.dispatch(1, mapOf("p.userName" to "admin", "p.password" to ciphered))

        val restrictedView = RestrictedViewMock.cast(rootView.contentView)
        assertEquals("John Smith", restrictedView.scope.nickName)
    }

    @Test
    fun aLoginTypedAnotherWay_isTheSameLogin_withoutAnAuthenticationServiceToo() = runTest {
        // the presenters check the password themselves here: the user is found by the login as a sign-in compares it
        LoginKeys(app).flip()

        val rootView = app.getRootView()!!
        val loginView = LoginViewMock.cast(rootView.contentView)
        val ciphered = Base64.getEncoder().encodeToString("admin".toByteArray())
        loginView.scope.dispatch(1, mapOf("p.userName" to " Admin ", "p.password" to ciphered))

        val restrictedView = RestrictedViewMock.cast(rootView.contentView)
        assertEquals("John Smith", restrictedView.scope.nickName)
    }

    @Test
    fun aLoginWithANoBreakSpaceAround_isTheSameLogin() = runTest {
        LoginKeys(app).flip()

        val rootView = app.getRootView()!!
        val loginView = LoginViewMock.cast(rootView.contentView)
        val ciphered = Base64.getEncoder().encodeToString("admin".toByteArray())
        // U+00A0, as a page pasted from elsewhere may carry: trimmed like any space
        loginView.scope.dispatch(1, mapOf("p.userName" to "\u00A0Admin\u00A0", "p.password" to ciphered))
        assertEquals("John Smith", RestrictedViewMock.cast(rootView.contentView).scope.nickName)
    }

    @Test
    fun aLoginOfOnlyNoBreakSpaces_isNotRecognized() = runTest {
        LoginKeys(app).flip()

        val rootView = app.getRootView()!!
        val loginView = LoginViewMock.cast(rootView.contentView)
        loginView.scope.onEnter("\u00A0\u00A0", "admin")
        assertEquals(1, LoginViewMock.cast(rootView.contentView).scope.error?.code, "refused before the call, as blank")
    }

    @Test
    fun testLoginSystemAccess() = runTest {
        LoginKeys(app).flip()

        val rootView = app.getRootView()!!

        val loginView = LoginViewMock.cast(rootView.contentView)
        loginView.scope.userName = "admin"
        loginView.scope.onEnter(loginView.scope.userName, "admin")

        val restrictedView = RestrictedViewMock.cast(rootView.contentView)

        assertTrue(!restrictedView.scope.nickName.isNullOrBlank(), "Invalid user name")
        assertTrue(restrictedView.scope.cartItemCount >= 0, "The number of items in the cart cannot be negative")
        assertTrue(restrictedView.scope.error == null, "The user should have been validated")

        val purchasesState = restrictedView.getPurchasesPanelScope()
        val productsState = restrictedView.getProductsPanelScope()

        assertNotNull(purchasesState.purchases, "Missing purchase list")
        assertNotNull(productsState.products, "Missing product list")

        // Simulate the view reporting capacity (no real view in tests)
        val purchasesMock = PurchasesPanelViewMock.cast(restrictedView.scope.purchasesPanel?.let(app::viewOf))
        purchasesMock.scope.onItemSizeCapacityChanged(3)

        assertEquals("John Smith", restrictedView.scope.nickName)
        assertEquals(0, restrictedView.scope.cartItemCount)

        // Pagination metadata
        assertEquals(1, purchasesState.page, "pages count from 1")
        assertEquals(3, purchasesState.pageSize)
        assertEquals(2, purchasesState.totalCount)

        assertEquals(2, purchasesState.purchases.size)

        assertEquals(DBReset.ADMIN_SECOND_PURCHASE_ID, purchasesState.purchases[0].id)
        assertEquals(47.97, purchasesState.purchases[0].total, 0.001)
        assertEquals(2, purchasesState.purchases[0].items.size)
        assertEquals("Wilson Ball", purchasesState.purchases[0].items[0])
        assertEquals("Thread Seal Tape", purchasesState.purchases[0].items[1])

        assertEquals(DBReset.ADMIN_FIRST_PURCHASE_ID, purchasesState.purchases[1].id)
        assertEquals(200.0, purchasesState.purchases[1].total, 0.001)
        assertEquals(1, purchasesState.purchases[1].items.size)
        assertEquals("Italian Design Coffee Maker", purchasesState.purchases[1].items[0])

        assertEquals(4, productsState.products!!.size)

        // in name order; the description is outside the panel's projection, so it does not come (null, not "unknown")
        assertEquals(
            listOf(DBReset.FLASH_DRIVE_2GB_ID, DBReset.COFFEE_MAKER_ID, DBReset.THREAD_SEAL_TAPE_ID, DBReset.WILSON_BALL_ID),
            productsState.products!!.map { it.id },
        )
        assertTrue(productsState.products!!.all { it.description == null })
    }

    @Test
    fun aSignInBrokenByAnError_doesNotLeaveTheFieldsDisabled() = runTest {
        LoginKeys(app).flip()
        val loginView = LoginViewMock.cast(app.getRootView()!!.contentView)

        val real = app.runner
        app.runner = object : ActionRunner {
            override suspend fun <O> run(action: ApiAction<O>): O =
                if (action is SignInChallenge) throw BrokenMachine() else real.run(action)
        }
        assertThrows(BrokenMachine::class.java) { runBlocking { loginView.scope.onEnter("admin", "admin") } }

        assertFalse(loginView.scope.loading, "the fields are enabled again")
        assertNull(app.subject)
    }

    private class BrokenMachine : Error("broken")
}
