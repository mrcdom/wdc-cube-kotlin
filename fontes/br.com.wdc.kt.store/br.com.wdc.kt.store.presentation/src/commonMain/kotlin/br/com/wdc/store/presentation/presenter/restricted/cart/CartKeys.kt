package br.com.wdc.store.presentation.presenter.restricted.cart

import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.store.presentation.presenter.RootPresenter
import br.com.wdc.store.presentation.presenter.RootKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys

/** The keys of the cart place. See [RootKeys]. */
class CartKeys(app: RootPresenter, intent: CubeIntent? = null) : HomeKeys(app, intent, PLACE) {

    companion object {
        const val PREFIX = "ct"

        val PLACE: CubeTreePlace = HomeKeys.PLACE.child("cart", ::CartPresenter)
    }

    private object A {
        /** Set by the product screen when what it added passed the most a cart takes: the cart tells the user. */
        const val QUANTITY_LIMITED = "$PREFIX-quantity-limited"
    }

    /**
     * Whether the cart is being opened right after an addition that was kept at the most a cart takes (not from the
     * address). The product screen leaves for the cart when it adds, so a notice on it would never be seen: it comes
     * here, next to the row that shows the quantity kept.
     */
    var quantityLimited: Boolean
        get() = intent.getAttribute(A.QUANTITY_LIMITED) == true
        set(value) = intent.setAttribute(A.QUANTITY_LIMITED, value.takeIf { it })
}
