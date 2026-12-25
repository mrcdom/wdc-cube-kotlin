package br.com.wdc.store.test

import br.com.wdc.store.presentation.StorageKeys
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartManager
import br.com.wdc.store.presentation.presenter.restricted.home.HomePresenter
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.StoreApplicationMock
import br.com.wdc.store.test.mock.viewimpl.CartViewMock
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import br.com.wdc.framework.commons.storage.InMemoryClientStorage
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** A page reload starts the application again on the same session: the cart comes back with it. */
class CartReloadTest {

    companion object {
        private val env = TestEnvironment()

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val sessionStore = InMemoryClientStorage()
    private val persistentStore = InMemoryClientStorage()
    private val apps = mutableListOf<StoreApplicationMock>()

    @AfterEach
    fun tearDown() = apps.forEach { it.release() }

    private fun newApp() = StoreApplicationMock(sessionStore, persistentStore).also { apps += it }

    private suspend fun signIn(app: StoreApplicationMock, user: String, password: String): RestrictedViewMock {
        LoginKeys(app).flip()
        val loginView = LoginViewMock.cast(app.getRootView()!!.contentView)
        loginView.scope.userName = user
        loginView.scope.onEnter(loginView.scope.userName, password)
        return RestrictedViewMock.cast(app.getRootView()!!.contentView)
    }

    private suspend fun addToCart(app: StoreApplicationMock, productId: Long, quantity: Int) {
        RestrictedViewMock.cast(app.getRootView()!!.contentView).getProductsPanelScope().onOpenProduct(productId)
        val home = RestrictedViewMock.cast(app.getRootView()!!.contentView)
        ProductViewMock.cast(home.contentView).scope.onAddToCart(quantity)
    }

    private suspend fun cartAfterReload(): CartViewMock {
        val app = newApp()
        CartKeys(app).flip()
        val home = RestrictedViewMock.cast(app.getRootView()!!.contentView)
        return CartViewMock.cast(home.contentView)
    }

    @Test
    fun theCart_survivesAReload_withItsQuantities_andTheHeaderCount() = runBlocking {
        val first = newApp()
        signIn(first, "admin", "admin")
        addToCart(first, DBReset.FLASH_DRIVE_2GB_ID, 2)
        addToCart(first, DBReset.WILSON_BALL_ID, 1)
        addToCart(first, DBReset.FLASH_DRIVE_2GB_ID, 1) // a product already in the cart also counts

        val cart = cartAfterReload()
        assertEquals(listOf(DBReset.FLASH_DRIVE_2GB_ID to 3, DBReset.WILSON_BALL_ID to 1), cart.scope.rows.map { it.id to it.quantity })
        assertTrue(cart.scope.rows.all { !it.name.isNullOrBlank() && it.price > 0.0 }, "names and prices read again")
        val home = RestrictedViewMock.cast(apps.last().getRootView()!!.contentView)
        assertEquals(4, home.scope.cartItemCount)
    }

    @Test
    fun anEmptiedCart_isForgotten() = runBlocking {
        val first = newApp()
        signIn(first, "admin", "admin")
        addToCart(first, DBReset.WILSON_BALL_ID, 1)
        val home = RestrictedViewMock.cast(first.getRootView()!!.contentView)
        home.scope.onOpenCart()
        val cartView = CartViewMock.cast(RestrictedViewMock.cast(first.getRootView()!!.contentView).contentView)
        cartView.scope.rows.single { it.id == DBReset.WILSON_BALL_ID }.onRemove()
        first.answer(true)
        assertNull(sessionStore.get(StorageKeys.CART))

        assertTrue(cartAfterReload().scope.rows.isEmpty())
    }

    @Test
    fun signingOut_forgetsTheCart() = runBlocking {
        val first = newApp()
        signIn(first, "admin", "admin")
        addToCart(first, DBReset.WILSON_BALL_ID, 1)
        assertNotNull(sessionStore.get(StorageKeys.CART))
        RestrictedViewMock.cast(first.getRootView()!!.contentView).scope.onExit()
        first.answer(true)
        assertNull(sessionStore.get(StorageKeys.CART))
    }

    @Test
    fun anotherUsersCart_isIgnored() = runBlocking {
        // the session kept a cart that belongs to someone else
        sessionStore.set(StorageKeys.CART, CartManager.Snapshot(-1L, mapOf(DBReset.WILSON_BALL_ID to 2)).format())
        val app = newApp()
        signIn(app, "admin", "admin")
        HomeKeys(app).flip()
        val home = RestrictedViewMock.cast(app.getRootView()!!.contentView)
        assertEquals(0, home.scope.cartItemCount)
    }

    @Test
    fun snapshot_roundTrips_andRefusesWhatIsNotOne() {
        val snapshot = CartManager.Snapshot(7L, linkedMapOf(3L to 2, 1L to 5))
        assertEquals("7|3:2,1:5", snapshot.format())
        assertEquals(snapshot, CartManager.Snapshot.parse(snapshot.format()))
        assertEquals(CartManager.Snapshot(7L, emptyMap()), CartManager.Snapshot.parse("7|"))
        for (bad in listOf(null, "", "x|1:2", "7", "7|1:x", "7|1")) {
            assertNull(CartManager.Snapshot.parse(bad), bad)
        }
    }
}
