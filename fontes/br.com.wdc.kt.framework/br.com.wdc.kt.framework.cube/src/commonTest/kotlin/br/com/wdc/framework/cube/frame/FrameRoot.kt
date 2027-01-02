package br.com.wdc.framework.cube.frame

import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeIntent

/**
 * The root presenter, the [number]-th the application made, shown on the application's [FrameScope]: while it
 * lives, it takes the frame's clicks into [clicks].
 */
internal open class FrameRoot(
    app: FrameApp,
    protected val number: Int,
    clicks: ClickLog,
) : AbstractCubePresenter<FrameApp, FrameScope>(app, app.frame) {

    init {
        scope.onClick.bind { clicks.received += "root $number" }
    }

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean =
        true
}
