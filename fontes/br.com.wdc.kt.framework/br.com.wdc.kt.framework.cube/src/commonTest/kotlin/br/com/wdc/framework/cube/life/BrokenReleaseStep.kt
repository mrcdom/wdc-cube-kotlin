package br.com.wdc.framework.cube.life

/** A step that fails when released, after doing what a step does. */
internal class BrokenReleaseStep(app: LifeApp, name: String, trail: StepTrail) : Step(app, name, trail) {

    override fun release() {
        super.release()
        throw IllegalStateException("$name cannot be released")
    }
}
