package br.com.wdc.framework.cube.frame

import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeTreePlace

/** Makes the [number]-th root presenter of a [FrameApp], writing the clicks it takes to `clicks`. */
internal typealias FrameRootFactory = (app: FrameApp, number: Int, clicks: ClickLog) -> FrameRoot

/**
 * An application that keeps its page [frame]: each navigation that finds no root presenter alive makes the next
 * one of [roots], which takes the frame's clicks into [clicks].
 */
internal class FrameApp(
    roots: List<FrameRootFactory>,
    private val clicks: ClickLog,
) : CubeApplication(listOf(ROOT)) {

    val frame = FrameScope()

    private val nextRoots = ArrayDeque(roots)

    /** How many root presenters the application made. */
    var made = 0
        private set

    private fun nextRoot(): FrameRoot = nextRoots.removeFirst()(this, ++made, clicks)

    private companion object {
        val ROOT = CubeTreePlace.root("frame") { app: FrameApp -> app.nextRoot() }
    }
}
