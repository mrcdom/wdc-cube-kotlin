package br.com.wdc.framework.cube.life

import kotlinx.coroutines.CompletableDeferred

/** The test's record of what the steps did, and the gates a test holds them at. */
internal class StepTrail {

    /** What each step did, in order: applied, computes, computed, released. */
    val log = mutableListOf<String>()

    /** A step with a gate waits for it in `applyParameters`, as one that loads its data does. */
    val gates = mutableMapOf<String, CompletableDeferred<Unit>>()

    /** The places each step found alive in the application while it was being released. */
    val seenAtRelease = mutableMapOf<String, List<String>>()
}
