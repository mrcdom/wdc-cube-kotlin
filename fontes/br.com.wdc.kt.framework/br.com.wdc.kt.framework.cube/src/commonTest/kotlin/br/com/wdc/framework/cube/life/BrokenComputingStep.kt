package br.com.wdc.framework.cube.life

/** A step whose derived fields cannot be computed: it starts and fails before it is done. */
internal class BrokenComputingStep(app: LifeApp, name: String, trail: StepTrail) : Step(app, name, trail) {

    override fun commitComputedState() {
        trail.log += "$name computes"
        throw IllegalStateException("$name cannot compute")
    }
}
