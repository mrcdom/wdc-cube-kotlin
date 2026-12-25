package br.com.wdc.store.presentation.presenter.restricted.cart.structs

import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo

/** A line of the cart as the cart manager keeps it; no scope carries it (a line is a [br.com.wdc.store.presentation.presenter.restricted.cart.CartItemScope]). */
class CartItem {

    var id: Long = 0
    var image: String? = null
    var name: String? = null
    var price: Double = 0.0
    var quantity: Int = 0

    fun copy(): CartItem = CartItem().also {
        it.id = id
        it.image = image
        it.name = name
        it.price = price
        it.quantity = quantity
    }

    companion object {
        fun create(product: ProductInfo, quantity: Int): CartItem {
            val item = CartItem()
            item.id = product.id
            item.name = product.name
            item.image = product.image
            item.price = product.price
            item.quantity = quantity
            return item
        }
    }
}
