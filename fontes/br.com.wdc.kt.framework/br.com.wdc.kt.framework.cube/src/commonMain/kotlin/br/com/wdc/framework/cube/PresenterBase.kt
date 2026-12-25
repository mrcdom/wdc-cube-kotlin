package br.com.wdc.framework.cube

/**
 * Common contract for all presenters in the Cube architecture.
 * Guarantees access to the application instance and lifecycle release.
 *
 * Implemented by every presenter ([AbstractPresenter]), the root of the place tree included.
 */
interface PresenterBase {
    val app: CubeApplication

    /**
     * The scope this presenter shows: every presenter has one, given when it is made ([EmptyScope] when it shows
     * nothing). The scope belongs to the application: while a
     * navigation runs, its fields' first values go to that navigation's journal, and a navigation that fails gives
     * them back ([ScopeJournal]).
     */
    val scope: Scope

    /**
     * Computes the calculated/derived fields the view reads from the presenter's scope.
     *
     * Called once per paint cycle, right before the scopes are read for painting: the view layer runs the
     * application's `commitComputedState()`, which runs every live presenter's.
     */
    fun commitComputedState() {}

    /** Lets go of what the presenter holds, once it leaves the composition. Nothing by default. */
    fun release() {}
}
