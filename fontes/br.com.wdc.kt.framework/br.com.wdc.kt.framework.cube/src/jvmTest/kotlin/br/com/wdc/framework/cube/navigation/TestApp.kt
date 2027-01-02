package br.com.wdc.framework.cube.navigation

import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubePlace
import br.com.wdc.framework.cube.CubePresenter

class TestApp : CubeApplication() {

    var historyUpdateCount = 0
        private set

    /** What makes the presenter of a place, by its id, where a test gives one ([makes]). */
    private val makers = HashMap<Int, (TestApp) -> CubePresenter>()

    override fun updateHistory() {
        historyUpdateCount++
    }

    /** From now on, [place]'s presenter is what [maker] makes. */
    fun makes(place: CubePlace, maker: (TestApp) -> CubePresenter) {
        makers[place.id] = maker
    }

    /** [place]'s presenter: what the test gave ([makes]), else a plain [TestPresenter]. */
    fun make(place: CubePlace): CubePresenter = makers[place.id]?.invoke(this) ?: TestPresenter(this, place.id)

    fun presenterCount(): Int {
        var count = 0
        forEachPresenter { count++ }
        return count
    }
}
