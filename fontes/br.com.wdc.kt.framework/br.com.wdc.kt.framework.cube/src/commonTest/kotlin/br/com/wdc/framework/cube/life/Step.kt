package br.com.wdc.framework.cube.life

import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.EmptyScope

/** A step on the way to a place: it writes each part of its life to the [trail], and accepts every navigation. */
internal open class Step(
    app: LifeApp,
    protected val name: String,
    protected val trail: StepTrail,
) : AbstractCubePresenter<LifeApp, EmptyScope>(app, EmptyScope()) {

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        trail.log += "$name applied: place=${intent.place?.name} deepest=$deepest"
        trail.gates[name]?.await()
        return true
    }

    override fun commitComputedState() {
        trail.log += "$name computes"
        trail.log += "$name computed"
    }

    override fun release() {
        trail.log += "$name released"
        trail.seenAtRelease[name] = LifeApp.STEPS.filter { app.getPresenter(it.id) != null }.map { it.name }
    }
}
