package br.com.wdc.framework.cube.frame

import br.com.wdc.framework.cube.CubeIntent

/** A root presenter whose `applyParameters` fails, after it bound the frame's events. */
internal class FailingFrameRoot(app: FrameApp, number: Int, clicks: ClickLog) : FrameRoot(app, number, clicks) {

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean =
        throw IllegalStateException("root $number failed")
}
