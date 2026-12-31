package br.com.wdc.store.test.mock

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.framework.commons.storage.InMemoryClientStorage
import br.com.wdc.framework.cube.AlertScope
import br.com.wdc.framework.cube.ConfirmScope
import br.com.wdc.framework.cube.CubePresenter
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.test.TestDialogs
import br.com.wdc.framework.cube.test.TestHost
import br.com.wdc.framework.cube.test.TestViews
import br.com.wdc.store.api.impl.StoreApiImpls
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
import kotlin.reflect.KClass

/**
 * The store with no view and no server: its client is a [TestHost] (the calls off the turn, the history, the storages,
 * a fixed clock and locale), and each scope is drawn by a view mock, made the first time a test asks for it.
 * [sessionStore] is the tab's storage and [persistentStore] the one kept across runs: a page reload is a new
 * application on the same storages. With [signsItsAddresses] it stands for a web client that signs its addresses, which
 * reads the user's key for that after each sign-in.
 */
class StoreApplicationMock(
    sessionStore: ClientStorage = InMemoryClientStorage(),
    persistentStore: ClientStorage = InMemoryClientStorage(),
    override val signsItsAddresses: Boolean = false,
) : StoreApplication() {

    /**
     * The client: what is held, the history, the storages. A remote view's cipher stands in as plain Base64: the tests
     * check who deciphers, not the cipher.
     */
    val host = TestHost(this, sessionStore, persistentStore) { String(Base64.getDecoder().decode(it), Charsets.UTF_8) }

    init {
        useHost(host)
    }

    /**
     * The test views — a rendering technology of their own: which view draws each scope class. From the time a view
     * is made, a change in its scope counts as a repaint of it ([AbstractViewMock.updates]).
     */
    private val views = TestViews<AbstractViewMock<*>>()
        .mock(RootScope::class) { RootViewMock(this, it) }
        .mock(LoginScope::class) { LoginViewMock(this, it) }
        .mock(HomeScope::class) { RestrictedViewMock(this, it) }
        .mock(CartScope::class) { CartViewMock(this, it) }
        .mock(CartItemScope::class) { CartItemViewMock(this, it) }
        .mock(ProductScope::class) { ProductViewMock(this, it) }
        .mock(ReceiptScope::class) { ReceiptViewMock(this, it) }
        .mock(ProductsPanelScope::class) { ProductsPanelViewMock(this, it) }
        .mock(PurchasesPanelScope::class) { PurchasesPanelViewMock(this, it) }
        .mock(ConfirmScope::class) { ConfirmViewMock(this, it) }
        .mock(AlertScope::class) { AlertViewMock(this, it) }

    private fun <S : Scope> TestViews<AbstractViewMock<*>>.mock(type: KClass<S>, make: (S) -> AbstractViewMock<*>) =
        register(type) { scope -> make(scope).also { scope.setUpdater(it.updater) } }

    /** The live presenter whose scope is [scope], or `null`. */
    fun presenterOf(scope: Scope): CubePresenter? {
        var found: CubePresenter? = null
        forEachPresenter { if (it.scope === scope) found = it }
        return found
    }

    /** The view that draws [scope], made the first time a test asks for it. */
    fun viewOf(scope: Scope): AbstractViewMock<*> = views.viewOf(scope)!!

    /** The question on screen ([dialogs]); fails when there is none. */
    val question: ConfirmScope<*> get() = TestDialogs.confirm(dialogs)

    /** The alert on screen ([dialogs]); fails when there is none. */
    val alert: AlertScope<*> get() = TestDialogs.alert(dialogs)

    /** Answers the question on screen, as the user would. */
    suspend fun answer(yes: Boolean) = TestDialogs.answer(dialogs, yes)

    /** Closes the alert on screen, as the user would, and gives what it said. */
    suspend fun closeAlert(): AlertScope<*> = TestDialogs.closeAlert(dialogs)

    /**
     * The server's actions, run here for the user the session's access token names, as a remote view runs them
     * ([StoreApiImpls.actions]), once the test's environment started the server's registry. A token refused as expired
     * is renewed once by the runner, as by the app's ([runnerFor]).
     */
    public override var runner: ActionRunner = StoreApiImpls.actions(
        session = { session },
        // the client's address and locale the host stands for, as a remote view passes its client's, and the
        // application's clock: an action's "now" is the presentation's, the test host's fixed moment
        clientAddress = { clientAddress },
        locale = { clientLocale },
        clock = { clock },
    )

    /**
     * A runner like this app's, over this session, whose caller [registry]'s authenticator tells from the token, through
     * the actions' codecs, as a client's would go: a test that refuses a token gives a registry of its own
     * ([StoreApiImpls.registry]).
     */
    fun runnerFor(registry: ApiRegistry): ActionRunner =
        LocalActionRunner(
            registry.invoker(),
            throughCodecs = true,
            session = { session },
            // the client's address and locale the host stands for, as a remote view passes its client's, and the
            // application's clock: an action's "now" is the presentation's, the test host's fixed moment
            clientAddress = { clientAddress },
            locale = { clientLocale },
            clock = { clock },
        )

    /** The tests start from the root scope; every other view is asked for from the scope that holds it. */
    fun getRootView(): RootViewMock? = viewOf(rootScope) as? RootViewMock
}
