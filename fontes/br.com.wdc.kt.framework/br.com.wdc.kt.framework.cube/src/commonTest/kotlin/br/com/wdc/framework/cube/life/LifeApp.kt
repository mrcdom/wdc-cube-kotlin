package br.com.wdc.framework.cube.life

import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.framework.cube.TestRoot

/** Makes the step named `name` of a [LifeApp], writing to `trail`. */
internal typealias StepFactory = (app: LifeApp, name: String, trail: StepTrail) -> Step

/**
 * An application of two branches below its root: `outer`, with `inner` nested in it, and `other`. Each place shows a
 * [Step] writing to [trail]; [faulty] names the steps a faulty one takes the place of.
 */
internal class LifeApp(
    private val trail: StepTrail,
    private val faulty: Map<String, StepFactory> = emptyMap(),
) : CubeApplication(listOf(ROOT, OUTER, INNER, OTHER)) {

    private fun step(name: String): Step = (faulty[name] ?: ::Step)(this, name, trail)

    companion object {
        val ROOT = CubeTreePlace.root("life") { app: LifeApp -> TestRoot(app) }
        val OUTER = ROOT.child("life-outer") { app: LifeApp -> app.step("outer") }
        val INNER = OUTER.child("life-inner") { app: LifeApp -> app.step("inner") }
        val OTHER = ROOT.child("life-other") { app: LifeApp -> app.step("other") }

        /** The places that show a step. */
        val STEPS = listOf(OUTER, INNER, OTHER)
    }
}
