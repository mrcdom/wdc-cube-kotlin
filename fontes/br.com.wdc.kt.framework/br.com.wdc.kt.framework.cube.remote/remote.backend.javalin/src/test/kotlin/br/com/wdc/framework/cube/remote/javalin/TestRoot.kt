package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.framework.cube.EmptyScope

/** What a test application does when a navigation steps through the root ([TEST_ROOT]). */
internal interface RootStep {
    suspend fun atTheRoot(initialization: Boolean) {}
}

/** The root of the test applications that have no places of their own: it shows nothing and hands the navigation on. */
internal val TEST_ROOT: CubeTreePlace = CubeTreePlace.root("page") { app: CubeApplication -> TestRootPresenter(app) }

private class TestRootPresenter(app: CubeApplication) : AbstractCubePresenter<CubeApplication, EmptyScope>(app, EmptyScope()) {

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        (app as? RootStep)?.atTheRoot(initialization)
        return true
    }
}
