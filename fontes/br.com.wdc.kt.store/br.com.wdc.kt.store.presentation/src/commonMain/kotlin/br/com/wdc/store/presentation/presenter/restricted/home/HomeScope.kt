package br.com.wdc.store.presentation.presenter.restricted.home

import br.com.wdc.framework.cube.Event
import br.com.wdc.framework.cube.EventOf
import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeError
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.presenter.restricted.home.structs.PurchaseInfo
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo

/**
 * The home: its header, the place below it, and its two panels — segments of this scope, declared in this file
 * because they are parts of the same screen.
 */
class HomeScope : Scope() {

    companion object {
        /** The client component that paints this scope in a remote view: its id in the bridge protocol. */
        const val CLASS_ID = "473dbdd7a36a"
    }

    /** The scope of the place below the home (product, cart, receipt), or none. */
    var content: Scope? by prop(null)
    var productsPanel: ProductsPanelScope? by prop(null)
    var purchasesPanel: PurchasesPanelScope? by prop(null)
    var nickName: String? by prop(null)
    var cartItemCount: Int by prop(0)
    var error: ScopeError<Message>? by prop(null)

    val onExit: Event = event(1)
    val onOpenCart: Event = event(2)
}

/** The home's products panel: the catalog, without descriptions. */
class ProductsPanelScope : Scope() {

    companion object {
        /** The client component that paints this scope in a remote view: its id in the bridge protocol. */
        const val CLASS_ID = "a1b2c3d4e5f6"
    }

    var products: List<ProductInfo>? by prop(null)

    val onOpenProduct: EventOf<Long?> = eventOf(1, FormParam.asLong("p.productId"))
}

/** The home's purchases panel: one page of the user's statement. */
class PurchasesPanelScope : Scope() {

    companion object {
        /** The client component that paints this scope in a remote view: its id in the bridge protocol. */
        const val CLASS_ID = "b3c4d5e6f7a8"
    }

    var purchases: List<PurchaseInfo> by prop(emptyList())

    /** The page shown, counted from 1 as a person counts: what the view shows, and what it sends to change it. */
    var page: Int by prop(1)
    var pageSize: Int by prop(-1)
    var totalCount: Int by prop(0)

    val onOpenReceipt: EventOf<Long?> = eventOf(1, FormParam.asLong("p.purchaseId"))
    /** Shows a page, counted from 1; one past the last shows the last. */
    val onPageChange: EventOf<Int?> = eventOf(2, FormParam.asInt("p.page"))
    /** How many rows fit on the screen, as the view measured them: it fires it without the user, so it is silent. */
    val onItemSizeCapacityChanged: EventOf<Int?> = eventOf(3, FormParam.asInt("p.capacity"), silent = true)
}
