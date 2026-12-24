package br.com.wdc.store.test.mock

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.framework.commons.storage.InMemoryClientStorage
import br.com.wdc.framework.cube.AlertScope
import br.com.wdc.framework.cube.ConfirmScope
import br.com.wdc.framework.cube.CubePresenter
import br.com.wdc.framework.cube.Scope
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.presenter.RootScope
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import br.com.wdc.store.presentation.presenter.restricted.cart.CartItemScope
import br.com.wdc.store.presentation.presenter.restricted.cart.CartScope
import br.com.wdc.store.presentation.presenter.restricted.home.HomeScope
import br.com.wdc.store.presentation.presenter.restricted.home.ProductsPanelScope
import br.com.wdc.store.presentation.presenter.restricted.home.PurchasesPanelScope
import br.com.wdc.store.presentation.presenter.restricted.products.ProductScope
import br.com.wdc.store.presentation.presenter.restricted.receipt.ReceiptScope
import br.com.wdc.store.test.mock.viewimpl.AbstractViewMock
import br.com.wdc.store.test.mock.viewimpl.AlertViewMock
import br.com.wdc.store.test.mock.viewimpl.CartItemViewMock
import br.com.wdc.store.test.mock.viewimpl.CartViewMock
import br.com.wdc.store.test.mock.viewimpl.ConfirmViewMock
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductsPanelViewMock
import br.com.wdc.store.test.mock.viewimpl.PurchasesPanelViewMock
import br.com.wdc.store.test.mock.viewimpl.ReceiptViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.mock.viewimpl.RootViewMock
import java.util.Base64
import java.util.Collections
import java.util.WeakHashMap
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * [sessionStore] is the tab's storage and [persistentStore] the one kept across runs: a page reload is a new application on the
 * same storages.
 */
class StoreApplicationMock(
    private val sessionStore: ClientStorage = InMemoryClientStorage(),
    private val persistentStore: ClientStorage = InMemoryClientStorage(),
) : StoreApplication() {

    /** The test views — a rendering technology of their own: which view draws each scope class. */
    private val catalog: Map<KClass<out Scope>, (Scope) -> AbstractViewMock<*>> = mapOf(
        RootScope::class to { RootViewMock(this, it as RootScope) },
        LoginScope::class to { LoginViewMock(this, it as LoginScope) },
        HomeScope::class to { RestrictedViewMock(this, it as HomeScope) },
        CartScope::class to { CartViewMock(this, it as CartScope) },
        CartItemScope::class to { CartItemViewMock(this, it as CartItemScope) },
        ProductScope::class to { ProductViewMock(this, it as ProductScope) },
        ReceiptScope::class to { ReceiptViewMock(this, it as ReceiptScope) },
        ProductsPanelScope::class to { ProductsPanelViewMock(this, it as ProductsPanelScope) },
        PurchasesPanelScope::class to { PurchasesPanelViewMock(this, it as PurchasesPanelScope) },
        ConfirmScope::class to { ConfirmViewMock(this, it as ConfirmScope<*>) },
        AlertScope::class to { AlertViewMock(this, it as AlertScope<*>) },
    )

    /** The live presenter whose scope is [scope], or `null`. */
    fun presenterOf(scope: Scope): CubePresenter? {
        var found: CubePresenter? = null
        forEachPresenter { if (it.scope === scope) found = it }
        return found
    }

    /** The views made so far; weak on the scope, so a scope that went away takes its view with it. */
    private val views: MutableMap<Scope, AbstractViewMock<*>> = Collections.synchronizedMap(WeakHashMap())

    /**
     * The view that draws [scope], made the first time a test asks for it: from then on, a change in the scope counts
     * as a repaint of it ([AbstractViewMock.updates]).
     */
    fun viewOf(scope: Scope): AbstractViewMock<*> = views.getOrPut(scope) {
        val factory = catalog[scope::class]
            ?: throw IllegalStateException("No view mock for ${scope::class.simpleName}")
        factory(scope).also { scope.setUpdater(it.updater) }
    }

    /** The question on screen ([dialogs]); fails when there is none. */
    val question: ConfirmScope<*>
        get() = rootScope.dialog as? ConfirmScope<*> ?: throw IllegalStateException("No question on screen: ${rootScope.dialog}")

    /** The alert on screen ([dialogs]); fails when there is none. */
    val alert: AlertScope<*>
        get() = rootScope.dialog as? AlertScope<*> ?: throw IllegalStateException("No alert on screen: ${rootScope.dialog}")

    /** Answers the question on screen, as the user would. */
    suspend fun answer(yes: Boolean) = if (yes) question.onYes() else question.onNo()

    /** Closes the alert on screen, as the user would, and gives what it said. */
    suspend fun closeAlert(): AlertScope<*> = alert.also { it.onClose() }

    /** A remote view's cipher stands in as plain Base64: the tests check who deciphers, not the cipher. */
    override fun decipherClientValue(text: String): String = String(Base64.getDecoder().decode(text), Charsets.UTF_8)

    override fun clientSessionStore(): ClientStorage = sessionStore

    override fun clientPersistentStore(): ClientStorage = persistentStore

    /**
     * The server's actions, run here for the user the session's access token names, as a remote view runs them;
     * through their codecs, as a client's would go: what an action answers is what crosses the network. A token
     * refused as expired is renewed once by the runner, as by the app's ([runnerFor]).
     */
    override var actions: ActionRunner = runnerFor { token ->
        StoreCaller.of(token?.let { AuthenticationService.BEAN.getOrNull()?.resolveToken(it) })
    }

    /**
     * A runner like this app's, over this session, whose caller [caller] makes from the token: a test that refuses a
     * token makes its own.
     */
    fun runnerFor(caller: (token: String?) -> StoreCaller?): ActionRunner =
        LocalActionRunner(StoreApiImpls.invoker, throughCodecs = true, session = { session }, caller = caller)

    /** The tests start from the root scope; every other view is asked for from the scope that holds it. */
    fun getRootView(): RootViewMock? = viewOf(rootScope) as? RootViewMock

    override fun updateHistory() {
        // NOOP
    }

    /**
     * A load off the turn runs at once, here: the server's actions run in-process and never really suspend, so the
     * call is done before [startOffTurn] returns, and its answer is applied as soon as the action or navigation that
     * started it gives up the turn — a test sees the data when the navigation returns.
     */
    override fun startOffTurn(call: suspend () -> Unit) {
        CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) { call() }
    }
}
