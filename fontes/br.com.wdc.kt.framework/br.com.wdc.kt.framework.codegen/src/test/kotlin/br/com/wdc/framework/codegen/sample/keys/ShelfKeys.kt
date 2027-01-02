package br.com.wdc.framework.codegen.sample.keys

import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeKeys
import br.com.wdc.framework.cube.CubePlace
import br.com.wdc.framework.cube.EmptyScope

class ShelfApp : CubeApplication(listOf(ShelfKeys.PLACE))

class ShelfPresenter(app: ShelfApp) : AbstractCubePresenter<ShelfApp, EmptyScope>(app, EmptyScope())

/** The keys of the only place. */
class ShelfKeys(app: ShelfApp, intent: CubeIntent? = null) : CubeKeys<ShelfApp>(app, intent, PLACE) {

    companion object {
        const val PREFIX = "sh"

        val PLACE: CubePlace = CubePlace.root("shelf", ::ShelfPresenter)
    }
}
