package br.com.wdc.store.presentation.presenter.restricted.cart

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.store.api.purchase.PurchaseCreate
import br.com.wdc.store.presentation.presenter.restricted.cart.structs.CartItem
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo
import kotlinx.coroutines.CancellationException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

class CartManager {

    companion object {
        private val LOG = Log.getLogger("CartManager")

        /** The most units of one product a cart holds: what is asked beyond it stays at it, and the caller is told. */
        const val MAX_QUANTITY = 9_999

        /** [quantity] within what a cart item may hold, however far out it was asked (the sum is made wide). */
        private fun kept(quantity: Long): Kept = Kept(
            quantity = quantity.coerceIn(1L, MAX_QUANTITY.toLong()).toInt(),
            limited = quantity > MAX_QUANTITY,
        )
    }

    /**
     * What a cart item holds after a quantity was asked for it. [limited] says that more than [MAX_QUANTITY] was
     * asked and the item stayed at it: the cart is the one that knows its bound, so whoever asked reads this instead
     * of comparing again — and tells the user.
     */
    data class Kept(val quantity: Int, val limited: Boolean)

    /**
     * What a cart keeps between page reloads: whose it is and how many of each product, in the cart's order. Written
     * as `userId|productId:quantity,productId:quantity`; names and prices are read again from the products.
     */
    data class Snapshot(val userId: Long, val quantities: Map<Long, Int>) {

        fun format(): String =
            "$userId|" + quantities.entries.joinToString(",") { (productId, quantity) -> "$productId:$quantity" }

        companion object {
            /** The snapshot written by [format], or `null` if the text is not one. */
            fun parse(text: String?): Snapshot? {
                if (text.isNullOrBlank()) return null
                val userId = text.substringBefore('|', "").toLongOrNull() ?: return null
                val items = text.substringAfter('|')
                val quantities = LinkedHashMap<Long, Int>()
                if (items.isNotEmpty()) {
                    for (item in items.split(',')) {
                        val productId = item.substringBefore(':', "").toLongOrNull() ?: return null
                        quantities[productId] = item.substringAfter(':').toIntOrNull() ?: return null
                    }
                }
                return Snapshot(userId, quantities)
            }
        }
    }

    private val cart: MutableList<CartItem> = ArrayList()

    /**
     * The id under which [commit] buys this cart, made at the first attempt and kept until the cart changes or the
     * purchase is made: an attempt whose answer was lost is sent again under the same id, and the server answers the
     * purchase it already made instead of making a second one. It lives with the cart in memory, not across a reload.
     */
    private var checkoutId: String? = null

    /** The cart changed: what [commit] buys next is another purchase. */
    private fun changed() {
        checkoutId = null
        for (listener in ArrayList(changeListenerMap.values)) {
            listener()
        }
    }

    private var listenerIdGen: Int = 0
    private val commitListenerMap: MutableMap<Int, suspend () -> Unit> = HashMap()
    private val changeListenerMap: MutableMap<Int, () -> Unit> = HashMap()

    fun addCommitListener(listener: suspend () -> Unit): () -> Unit {
        val listenerID = listenerIdGen++
        commitListenerMap[listenerID] = listener
        return { commitListenerMap.remove(listenerID) }
    }

    fun addChangeListener(listener: () -> Unit): () -> Unit {
        val listenerID = listenerIdGen++
        changeListenerMap[listenerID] = listener
        return { changeListenerMap.remove(listenerID) }
    }

    /**
     * A snapshot of the cart: copies, not the cart's own items. The scope that holds it then changes only when
     * it is assigned again — an observed field sees the new list, and the cart's later changes don't leak into a
     * list already painted.
     */
    fun getCartItems(): List<CartItem> = cart.map { it.copy() }

    /**
     * Adds [quantity] units of the product to what the cart already has of it. Answers what the item holds now: the
     * sum, or the most a cart takes when the sum passes it ([Kept.limited]).
     */
    fun addProduct(product: ProductInfo, quantity: Int): Kept {
        var kept: Kept? = null
        for (item in cart) {
            if (item.id == product.id) {
                kept = kept(item.quantity.toLong() + quantity)
                item.quantity = kept.quantity
                break
            }
        }

        if (kept == null) {
            kept = kept(quantity.toLong())
            cart.add(CartItem.create(product, kept.quantity))
        }
        // in both cases the cart changed: the header counter depends on this notice
        changed()
        return kept
    }

    /**
     * Sets how many units of the product the cart has. Answers what the item holds now — [quantity], or the most a
     * cart takes when more was asked ([Kept.limited]) — or `null` when the product is not in the cart.
     */
    fun modifyProductQuantity(productId: Long, quantity: Int): Kept? {
        var kept: Kept? = null
        var modified = false

        for (cartItem in cart) {
            if (cartItem.id == productId) {
                kept = kept(quantity.toLong())
                if (cartItem.quantity != kept.quantity) {
                    cartItem.quantity = kept.quantity
                    modified = true
                }
                break
            }
        }

        // the same quantity again is the same cart: a checkout tried before is still the same purchase
        if (modified) changed()

        return kept
    }

    fun removeProduct(productId: Long): Boolean {
        var modified = false

        val it = cart.iterator()
        while (it.hasNext()) {
            val cartItem = it.next()
            if (cartItem.id == productId) {
                it.remove()
                modified = true
                break
            }
        }

        if (modified) changed()

        return modified
    }

    /**
     * Brings the cart to what its products cost now ([prices], by product id): each item takes its product's current
     * price, and an item whose product is not there — it no longer exists, and cannot be bought — leaves the cart.
     * Answers the ids of the products that left.
     */
    fun reprice(prices: Map<Long, Double>): List<Long> {
        val gone = ArrayList<Long>()
        val it = cart.iterator()
        while (it.hasNext()) {
            val cartItem = it.next()
            val price = prices[cartItem.id]
            if (price == null) {
                gone.add(cartItem.id)
                it.remove()
            } else {
                cartItem.price = price
            }
        }

        // the header counter and the cart kept for a reload hold quantities, not prices: they change only with an item
        if (gone.isNotEmpty()) changed()

        return gone
    }

    /**
     * Buys what is in the cart, as the session's user, through [actions] ([PurchaseCreate]), empties it and tells the
     * listeners; answers the purchase id. Each item costs what its product costs when the purchase is recorded: the
     * cart's price is what the screen showed, not what is charged. A cart the server refuses (a quantity below 1) is an
     * [br.com.wdc.framework.api.ApiException] `purchase.INVALID_ITEM`, a product gone `purchase.PRODUCT_NOT_FOUND`.
     * Once the purchase is recorded it is made, whatever a listener does: a listener that fails (the home reloading
     * its panels with the network gone) is logged, and the caller still gets the purchase — told of a failure, the
     * user would buy it all again. A failed attempt keeps its checkout id: the next one, of the same cart, is the same
     * purchase, whether or not the server had made it.
     */
    @OptIn(ExperimentalUuidApi::class)
    suspend fun commit(actions: ActionRunner): Long {
        val id = checkoutId ?: Uuid.random().toString().also { checkoutId = it }
        val lines = cart.map { PurchaseCreate.PurchaseLine(it.id, it.quantity) }
        val purchaseId = actions.run(PurchaseCreate(PurchaseCreate.Checkout(id, lines))).purchaseId
        clear()

        for (listener in ArrayList(changeListenerMap.values)) {
            try {
                listener()
            } catch (caught: Exception) {
                LOG.error("A cart listener failed after purchase $purchaseId", caught)
            }
        }

        for (listener in ArrayList(commitListenerMap.values)) {
            try {
                listener()
            } catch (caught: CancellationException) {
                throw caught
            } catch (caught: Exception) {
                LOG.error("A cart listener failed after purchase $purchaseId", caught)
            }
        }
        return purchaseId
    }

    /** The cart's [Snapshot], for the given owner. */
    fun snapshot(userId: Long): Snapshot = Snapshot(userId, cart.associateTo(LinkedHashMap()) { it.id to it.quantity })

    fun getItemCount(): Int {
        var count = 0
        for (item in cart) {
            count += item.quantity
        }
        return count
    }

    fun getSize(): Int = cart.size

    fun clear() {
        cart.clear()
        checkoutId = null
    }
}
