package br.com.wdc.store.presentation.presenter.open

import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubePlace
import br.com.wdc.store.presentation.presenter.RootKeys
import br.com.wdc.store.presentation.StoreApplication

/** The keys of the open branch (the places with no user). A guard place: alone, it goes on to the login. See [RootKeys]. */
open class OpenKeys protected constructor(app: StoreApplication, intent: CubeIntent?, place: CubePlace) :
    RootKeys(app, intent, place) {

    constructor(app: StoreApplication, intent: CubeIntent? = null) : this(app, intent, PLACE)

    companion object {
        const val PREFIX = "op"

        val PLACE: CubePlace = RootKeys.PLACE.child("open", ::OpenPresenter)
    }
}
