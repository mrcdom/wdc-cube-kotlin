package br.com.wdc.framework.cube.todomvc

import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeKeys
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeSlot

/** The root ([TodoRoot]): goes on to the lists, or to the login with no session. */
open class RootKeys protected constructor(app: TodoApp, intent: CubeIntent?, place: CubeTreePlace) :
    CubeKeys<TodoApp>(app, intent, place) {

    constructor(app: TodoApp, intent: CubeIntent? = null) : this(app, intent, PLACE)

    /**
     * Shows [scope] in the slot the parent offered; a level with content offers a slot of its own for the level below
     * ([withParentSlot]). The slot never comes from the address: the parent puts it in the same navigation, so a
     * missing one is a mistake in the parent, and this fails, naming the place.
     */
    fun showInParent(scope: Scope) = intent.showScope(PARENT_SLOT, scope, place)

    /** Offers [slot] to the level below, where it shows its scope. */
    fun withParentSlot(slot: ScopeSlot) = apply { intent.setScopeSlot(PARENT_SLOT, slot) }

    companion object {
        val PLACE: CubeTreePlace = CubeTreePlace.root("start") { app: TodoApp -> TodoRoot(app) }
        private const val PARENT_SLOT = "rt-parent-slot"
    }
}

/** `login?lg-next=…`. */
class LoginKeys(app: TodoApp, intent: CubeIntent? = null) : RootKeys(app, intent, PLACE) {

    var next: String?
        get() = intent.getParameterAsString(NEXT)
        set(value) = intent.setParameter(NEXT, value)

    companion object {
        val PLACE = RootKeys.PLACE.child("login") { app: TodoApp -> LoginPresenter(app) }
        private const val NEXT = "lg-next"
    }
}

/** `lists`: the user's lists; the area every list lives in, which checks the session. */
open class ListsKeys protected constructor(app: TodoApp, intent: CubeIntent?, place: CubeTreePlace) :
    RootKeys(app, intent, place) {

    constructor(app: TodoApp, intent: CubeIntent? = null) : this(app, intent, PLACE)

    companion object {
        val PLACE = RootKeys.PLACE.child("lists") { app: TodoApp -> ListsPresenter(app) }
    }
}

/** `list?ls-id=…&ls-filter=…`: one presenter serves every list. */
open class ListKeys protected constructor(app: TodoApp, intent: CubeIntent?, place: CubeTreePlace) :
    ListsKeys(app, intent, place) {

    constructor(app: TodoApp, intent: CubeIntent? = null) : this(app, intent, PLACE)

    var listId: String?
        get() = intent.getParameterAsString(ID)
        set(value) = intent.setParameter(ID, value)

    /** all, active or completed; anything else is all. */
    var filter: String
        get() = intent.getParameterAsString(FILTER)?.takeIf { it == ACTIVE || it == COMPLETED } ?: ALL
        set(value) = intent.setParameter(FILTER, value.takeIf { it != ALL })

    companion object {
        val PLACE = ListsKeys.PLACE.child("list") { app: TodoApp -> ListPresenter(app) }

        private const val ID = "ls-id"
        private const val FILTER = "ls-filter"

        const val ALL = "all"
        const val ACTIVE = "active"
        const val COMPLETED = "completed"
    }
}

/** `todo?ls-id=…&td-id=…`: the detail of a todo, over its list. */
class TodoKeys(app: TodoApp, intent: CubeIntent? = null) : ListKeys(app, intent, PLACE) {

    var todoId: Long?
        get() = intent.getParameterAsLong(ID)
        set(value) = intent.setParameter(ID, value)

    companion object {
        val PLACE = ListKeys.PLACE.child("todo") { app: TodoApp -> TodoPresenter(app) }
        private const val ID = "td-id"
    }
}
