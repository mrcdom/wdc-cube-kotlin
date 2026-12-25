package br.com.wdc.store.api.purchase

import br.com.wdc.framework.api.ApiError

/** What more than one action of the purchases uses. */
object PurchaseStructs {

    /** The purchases' failures: `purchase.INVALID_ITEM`, … */
    enum class Error(override val status: Int, override val message: String) : ApiError {
        /** An empty cart, a quantity below 1, too many lines, or a checkout id that is none. */
        INVALID_ITEM(400, "A purchase has 1 to 1000 lines, each with a product and a quantity of at least 1."),

        /** A line of the purchase is of a product that does not exist. */
        PRODUCT_NOT_FOUND(404, "A product of the purchase does not exist."),

        /** The caller has no such purchase: someone else's is one that does not exist. */
        NOT_FOUND(404, "No such purchase of the signed-in user."),
        ;

        override val subject: String get() = "purchase"
    }
}
