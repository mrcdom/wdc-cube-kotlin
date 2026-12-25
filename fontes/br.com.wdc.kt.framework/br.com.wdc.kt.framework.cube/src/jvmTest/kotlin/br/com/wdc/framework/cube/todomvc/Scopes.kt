package br.com.wdc.framework.cube.todomvc

import br.com.wdc.framework.cube.Action
import br.com.wdc.framework.cube.ActionOf
import br.com.wdc.framework.cube.Scope

/** The page frame, the application's own scope: what the root shows, and the notices any presenter emits (R9). */
class AppScope : Scope() {

    var content: Scope? by prop(null)

    /**
     * The last notice, and how many were emitted: the view shows it as a toast when the count changes. Kept by a failed
     * navigation: a notice it emitted explains what happened, next to the failure.
     */
    var notice: String? by keptProp(null)
    var noticeSeq: Int by keptProp(0)

    /** How many unexpected errors were alerted: the view shows a toast when it changes. */
    var errorSeq: Int by prop(0)
}

class LoginScope : Scope() {

    var next: String? by prop(null)

    var onSignIn: ActionOf<String> = ActionOf.noop()
}

class ListsScope : Scope() {

    /** The names of the user's lists, as `id:name`. */
    var lists: List<String> by prop(emptyList())

    var content: Scope? by prop(null)

    var onOpenList: ActionOf<String> = ActionOf.noop()
}

/** The todos of one list. */
class ListScope : Scope() {

    var listId: String? by prop(null)
    var name: String? by prop(null)
    var sprint: Boolean by prop(false)

    /** The sprint clock (R3); `null` off a sprint list. */
    var clock: String? by prop(null)
    var filter: String by prop(ListKeys.ALL)

    /** The todos are on their way: the view shows the skeleton (R1). */
    var loading: Boolean by prop(false)

    /** Which load the list waits for: an answer of another one is dropped (R1). */
    var loadToken: Long by prop(0L)
    var rows: List<TodoRowScope> by scopes()

    /** What the user is typing in the new todo field: mirrored by the view, no redraw (R4). */
    var newTodoText: String by prop("")

    /** Derived from the rows before each paint (R10). */
    var remaining: Int by prop(0)
    var hasCompleted: Boolean by prop(false)
    var saving: Boolean by prop(false)

    /** The question waiting for an answer (R5); `null` when none is. */
    var confirm: ConfirmScope? by prop(null)

    /** The detail of a todo, over the list. */
    var detail: Scope? by prop(null)

    /** The tags shown on the list's header. */
    var tags: List<String> by prop(emptyList())

    var onAdd: Action = Action.NOOP
    var onSave: Action = Action.NOOP
    var onFilter: ActionOf<String> = ActionOf.noop()
    var onOpenTodo: ActionOf<Long> = ActionOf.noop()

    /** A row of the list: a segment with its own countdown (R7). */
    class TodoRowScope(val id: Long) : Scope() {

        var title: String? by prop(null)
        var done: Boolean by prop(false)
        var dueAt: Long? by prop(null)
        var countdown: String? by prop(null)

        var onToggle: Action = Action.NOOP
        var onDelete: Action = Action.NOOP
    }

    /** "Are you sure?": the answer comes from another action, the click on the dialog (R5). */
    class ConfirmScope : Scope() {

        var message: String? by prop(null)

        var onAnswer: ActionOf<Boolean> = ActionOf.noop()
    }
}

class TodoScope : Scope() {

    var todoId: Long? by prop(null)
    var title: String? by prop(null)

    var onClose: Action = Action.NOOP
}
