package br.com.wdc.store.presentation.presenter.restricted.home

import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.presenter.restricted.RestrictedKeys

/** The keys of the home and the places inside it. See [RootKeys]. */
open class HomeKeys protected constructor(app: StoreApplication, intent: CubeIntent?, place: CubeTreePlace) :
    RestrictedKeys(app, intent, place) {

    constructor(app: StoreApplication, intent: CubeIntent? = null) : this(app, intent, PLACE)

    companion object {
        const val PREFIX = "hm"

        val PLACE: CubeTreePlace = RestrictedKeys.PLACE.child("home", ::HomePresenter)

        /**
         * The last page an address may ask for. An address is user input: far beyond any statement, and small
         * enough for page × page size to stay an `Int`. A page past the end shows the last one that exists.
         */
        const val MAX_PURCHASES_PAGE = 1_000_000
    }

    private object P {
        /** The page of the purchases panel (0 is the first). */
        const val PURCHASES_PAGE = "$PREFIX-page"
    }

    /**
     * The page of the purchases panel: 0 to [MAX_PURCHASES_PAGE]; the first page (the default) leaves the address.
     */
    var purchasesPage: Int
        get() = intent.getParameterAsInteger(P.PURCHASES_PAGE)?.takeIf { it > 0 }?.coerceAtMost(MAX_PURCHASES_PAGE) ?: 0
        set(value) = intent.setParameter(P.PURCHASES_PAGE, value.takeIf { it > 0 }?.coerceAtMost(MAX_PURCHASES_PAGE))
}
