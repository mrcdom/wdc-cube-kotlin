package br.com.wdc.framework.cube.todomvc.support

/** The fault panel: each fault is armed by a test and fires once. */
class Faults {

    private val applyFailures = HashMap<String, Throwable>()
    private val releaseFailures = HashSet<String>()
    private var historyFailure: RuntimeException? = null

    /** The next `applyParameters` of [place] throws [failure] at its end, after its work. */
    fun failApply(place: String, failure: Throwable) {
        applyFailures[place] = failure
    }

    /** The next `release()` of [place] throws. */
    fun failRelease(place: String) {
        releaseFailures += place
    }

    /** The next history update throws. */
    fun failHistory(failure: RuntimeException) {
        historyFailure = failure
    }

    fun checkApply(place: String) {
        applyFailures.remove(place)?.let { throw it }
    }

    fun checkRelease(place: String) {
        if (releaseFailures.remove(place)) throw IllegalStateException("release of $place failed")
    }

    fun checkHistory() {
        val failure = historyFailure
        historyFailure = null
        if (failure != null) throw failure
    }
}
