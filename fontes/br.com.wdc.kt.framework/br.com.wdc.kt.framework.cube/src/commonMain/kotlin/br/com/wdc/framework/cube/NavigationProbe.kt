package br.com.wdc.framework.cube

import kotlinx.coroutines.CancellationException

/** What a navigation asked from outside another one calls before it starts, when a probe is installed. */
internal fun interface NavigationProbe {
    suspend fun beforeNavigation(app: CubeApplication, steps: List<CubePlace>, intent: CubeIntent)
}

/**
 * Runs, for a probe, a navigation to [steps] with a copy of [intent] as a trial: everything but the commit, then
 * undone as a failure would be. A failure of the navigation itself is undone as well; the real one will tell it. It
 * publishes no address, and what the next one does to the history stays as it was, for the navigation that follows.
 */
internal suspend fun CubeApplication.tryAndUndo(steps: List<CubePlace>, intent: CubeIntent) {
    val historyReplace = historyReplace
    val trial = navigate<CubeApplication>()
    trial.trial = true
    for (step in steps) trial.step(step)
    try {
        trial.execute(intent.copy())
    } catch (_: CubeNavigation.TrialEnd) {
        // undone as a failure would be
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        // the navigation fails by itself: undone as well, and the real one will say why
    } finally {
        // the mark is for the address the real one publishes, without what the trial asked
        this.historyReplace = historyReplace
    }
}
