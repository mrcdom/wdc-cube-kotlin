package br.com.wdc.framework.cube.life

import br.com.wdc.framework.cube.CubeIntent

/** A step whose `applyParameters` fails, after doing what a step does. */
internal class FailingStep(app: LifeApp, name: String, trail: StepTrail) : Step(app, name, trail) {

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        super.applyParameters(intent, initialization, deepest)
        throw IllegalStateException("$name failed")
    }
}
