package br.com.wdc.framework.cube

/**
 * A presenter with no place of its own, that takes care of a piece of its owner's screen with state of its own: a tab
 * with its own load, a card of a dashboard, a section of a settings page, a picker several screens host. Its owner —
 * the presenter of a place, or another child — makes it, and it lives while the owner keeps it:
 *
 * - it has its own scope, events, actions and loads ([Delivery]), each guarded as any presenter's, and its own
 *   dialogs ([Dialogs]);
 * - its owner shows its scope where it wants it, in a field of its own scope (`scope.tab = child.scope`), and decides
 *   which children exist, which one is shown and in what order: that is the owner's state, which the owner's
 *   `applyParameters` and `publishParameters` read and publish, handing each child its part;
 * - it is released with its owner, its own children first, or earlier, when the owner lets it go
 *   ([AbstractPresenter.releaseChild]); a released child runs nothing it bound, gets no answer, and its dialogs go
 *   away;
 * - one made while a navigation runs is released by that navigation's undo when the navigation fails. An owner that
 *   keeps such a child in a field of its own finds it released then ([isReleased]), and makes it again;
 * - its derived state ([commitComputedState]) is asked for with its owner's, before it.
 *
 * A piece of screen with no state of its own — what the owner fills, and whose events the owner binds — needs no
 * child: it is a segment, a smaller scope held in a field of the owner's.
 *
 * @param A the application
 * @param O the owner: who makes the child, and with whom it is released
 * @param S the child's scope
 * @throws IllegalStateException when [owner] was released already
 */
abstract class ChildPresenter<A : CubeApplication, O : AbstractPresenter<A, *>, S : Scope>(
    /** The presenter that made this child, and with whom it is released. */
    val owner: O,
    scope: S,
) : AbstractPresenter<A, S>(owner.app, scope) {

    init {
        owner.adopt(this)
        // inside a navigation, its undo releases the child when the navigation fails
        app.navigation?.openJournal?.childMade(this)
    }
}
