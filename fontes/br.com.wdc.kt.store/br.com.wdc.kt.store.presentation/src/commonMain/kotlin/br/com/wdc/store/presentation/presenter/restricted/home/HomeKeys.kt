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
         * The last page an address may ask for, counted from 1. An address is user input: far beyond any statement,
         * and small enough for page × page size to stay an `Int`. A page past the end shows the last one that exists.
         */
        const val MAX_PURCHASES_PAGE = 1_000_000
    }

    private object P {
        /** The page of the purchases panel, counted from 1 as a person counts; the first is left out. */
        const val PURCHASES_PAGE = "$PREFIX-page"
    }

    /**
     * The page of the purchases panel, counted from 1 (`hm-page=2` is the second): 1 to [MAX_PURCHASES_PAGE]; 1 when
     * the address carries none it can use. The first page (the default) leaves the address.
     */
    var purchasesPage: Int
        get() = intent.getParameterAsPage(P.PURCHASES_PAGE).coerceAtMost(MAX_PURCHASES_PAGE)
        set(value) = intent.setPageParameter(P.PURCHASES_PAGE, value.coerceAtMost(MAX_PURCHASES_PAGE))
}
