package br.com.wdc.store.presentation.presenter.restricted.products

import br.com.wdc.framework.cube.Action
import br.com.wdc.framework.cube.ActionOf
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeError
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo

class ProductScope : Scope() {

    companion object {
        /** The client component that paints this scope in a remote view: its id in the bridge protocol. */
        const val VID = "48b693f67410"
    }

    var product: ProductInfo? by field(null)
    var error: ScopeError<Message>? by field(null)

    /** Whether the signed-in user may change the price: the screen offers it; the server checks it again. */
    var priceEditable: Boolean by field(false)

    var onAddToCart: ActionOf<Int?> = ActionOf.noop()
    var onOpenProducts: Action = Action.NOOP

    /** Changes the price to what the user typed (form param `p.price`). */
    var onChangePrice: ActionOf<String?> = ActionOf.noop()
}
