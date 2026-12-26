package br.com.wdc.store.api

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.store.api.product.ProductListQuery
import br.com.wdc.store.api.product.ProductPricesQuery
import br.com.wdc.store.api.product.ProductImageUpdate
import br.com.wdc.store.api.product.ProductPriceUpdate
import br.com.wdc.store.api.product.ProductQuery
import br.com.wdc.store.api.purchase.PurchaseCreate
import br.com.wdc.store.api.purchase.PurchasesPageQuery
import br.com.wdc.store.api.purchase.ReceiptQuery
import br.com.wdc.store.api.session.SessionQuery
import br.com.wdc.store.api.session.SessionRenew
import br.com.wdc.store.api.session.SessionResume
import br.com.wdc.store.api.session.SignIn
import br.com.wdc.store.api.session.SignInChallenge
import br.com.wdc.store.api.session.SignOut

/**
 * The WDC Store's actions: what its presenters ask of the server, and nothing else. A package per subject holds its
 * actions and its `XxxStructs`; a structure only one action uses is nested in it.
 *
 * Each action is for the user who calls it — the one the session says, never one a request names —, and answers
 * structures of its own, with the fields its screen shows. Their implementations are the server's
 * (`:store-api-impl`).
 */
object StoreApi {

    /** Every action, for the server to serve and to check it does each. */
    val ALL: List<ActionContract<*, *, *>> = listOf(
        ProductListQuery.Contract,
        ProductPricesQuery.Contract,
        ProductQuery.Contract,
        ProductPriceUpdate.Contract,
        ProductImageUpdate.Contract,
        PurchasesPageQuery.Contract,
        ReceiptQuery.Contract,
        PurchaseCreate.Contract,
        SignInChallenge.Contract,
        SignIn.Contract,
        SessionResume.Contract,
        SessionRenew.Contract,
        SignOut.Contract,
        SessionQuery.Contract,
    )
}
