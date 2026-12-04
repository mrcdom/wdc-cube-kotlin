package br.com.wdc.framework.cube.todomvc

import br.com.wdc.framework.cube.Action
import br.com.wdc.framework.cube.ActionOf
import br.com.wdc.framework.cube.Scope

/** The page frame, the application's own scope: what the root shows, and the notices any presenter emits (R9). */
class AppScope : Scope() {

    var content: Scope? by field(null)

    /**
     * The last notice, and how many were emitted: the view shows it as a toast when the count changes. Kept by a failed
     * navigation: a notice it emitted explains what happened, next to the failure.
     */
    var notice: String? by keptField(null)
    var noticeSeq: Int by keptField(0)

    /** How many unexpected errors were alerted: the view shows a toast when it changes. */
    var errorSeq: Int by field(0)
}

class LoginScope : Scope() {

    var next: String? by field(null)

    var onSignIn: ActionOf<String> = ActionOf.noop()
}

class ListsScope : Scope() {

    /** The names of the user's lists, as `id:name`. */
    var lists: List<String> by field(emptyList())

    var content: Scope? by field(null)

    var onOpenList: ActionOf<String> = ActionOf.noop()
}

/** The todos of one list. */
class ListScope : Scope() {

    var listId: String? by field(null)
    var name: String? by field(null)
    var sprint: Boolean by field(false)

    /** The sprint clock (R3); `null` off a sprint list. */
    var clock: String? by field(null)
    var filter: String by field(ListKeys.ALL)

    /** The todos are on their way: the view shows the skeleton (R1). */
    var loading: Boolean by field(false)

    /** Which load the list waits for: an answer of another one is dropped (R1). */
    var loadToken: Long by field(0L)
    var rows: List<TodoRowScope> by scopes()

    /** What the user is typing in the new todo field: mirrored by the view, no redraw (R4). */
    var newTodoText: String by field("")

    /** Derived from the rows before each paint (R10). */
    var remaining: Int by field(0)
    var hasCompleted: Boolean by field(false)
    var saving: Boolean by field(false)

    /** The question waiting for an answer (R5); `null` when none is. */
    var confirm: ConfirmScope? by field(null)

    /** The detail of a todo, over the list. */
    var detail: Scope? by field(null)

    /** The tags shown on the list's header. */
    var tags: List<String> by field(emptyList())

    var onAdd: Action = Action.NOOP
    var onSave: Action = Action.NOOP
    var onFilter: ActionOf<String> = ActionOf.noop()
    var onOpenTodo: ActionOf<Long> = ActionOf.noop()

    /** A row of the list: a segment with its own countdown (R7). */
    class TodoRowScope(val id: Long) : Scope() {

        var title: String? by field(null)
        var done: Boolean by field(false)
        var dueAt: Long? by field(null)
        var countdown: String? by field(null)

        var onToggle: Action = Action.NOOP
        var onDelete: Action = Action.NOOP
    }

    /** "Are you sure?": the answer comes from another action, the click on the dialog (R5). */
    class ConfirmScope : Scope() {

        var message: String? by field(null)

        var onAnswer: ActionOf<Boolean> = ActionOf.noop()
    }
}

class TodoScope : Scope() {

    var todoId: Long? by field(null)
    var title: String? by field(null)

    var onClose: Action = Action.NOOP
}
