package br.com.wdc.store.presentation.presenter.restricted.cart

import br.com.wdc.framework.cube.Event
import br.com.wdc.framework.cube.EventOf
import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeError
import br.com.wdc.store.presentation.i18n.Message

class CartScope : Scope() {

    companion object {
        /** The client component that paints this scope in a remote view: its id in the bridge protocol. */
        const val CLASS_ID = "7eb485e5f843"
    }

    /** One row per product in the cart, each a view of its own. */
    var rows: List<CartItemScope> by scopes()

    /** The cart's total, computed here, not by the views. */
    var total: Double by field(0.0)
    var error: ScopeError<Message>? by field(null)

    val onBuy: Event = event(1)
    val onOpenProducts: Event = event(3)
}

/** A row of the cart: one product, its quantity and its own actions. */
class CartItemScope : Scope() {

    companion object {
        /** The client component that paints this scope in a remote view: its id in the bridge protocol. */
        const val CLASS_ID = "c8a1f0e2b7d4"
    }

    /** The product of the row. */
    var id: Long by field(0L)
    var name: String? by field(null)
    var image: String? by field(null)
    var price: Double by field(0.0)
    var quantity: Int by field(0)

    val onRemove: Event = event(1)
    val onModifyQuantity: EventOf<Int?> = eventOf(2, FormParam.int("p.quantity"))
}
