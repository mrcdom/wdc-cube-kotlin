package br.com.wdc.framework.codegen.sample.lost

import br.com.wdc.framework.codegen.sample.keys.ShelfKeys
import br.com.wdc.framework.cube.CubePlace

/** Declares a place and forgot to extend the keys of its parent. */
class LostKeys {
    companion object {
        val PLACE: CubePlace = ShelfKeys.PLACE
    }
}
