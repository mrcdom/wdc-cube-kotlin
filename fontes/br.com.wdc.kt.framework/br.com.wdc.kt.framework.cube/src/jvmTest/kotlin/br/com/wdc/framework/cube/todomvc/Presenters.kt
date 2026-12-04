package br.com.wdc.framework.cube.todomvc

import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.ScopeSlot

/** `login?lg-next=…`: signs in and goes back to `next`. */
class LoginPresenter(app: TodoApp) : AbstractCubePresenter<TodoApp, LoginScope>(app, LoginScope()) {

    private var ownerSlot: ScopeSlot? = null

    init {
        scope.onSignIn = actionOf { signIn(it) }
    }

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        val keys = LoginKeys(app, intent)
        ownerSlot = keys.parentSlot
        scope.next = keys.next
        ownerSlot!!.setScope(scope)
        app.faults.checkApply("login")
        return true
    }

    override fun publishParameters(intent: CubeIntent) {
        LoginKeys(app, intent).next = scope.next
    }

    private suspend fun signIn(user: String) {
        app.session.signIn(user, app.clock.now)
        val next = scope.next
        if (next != null) app.flip(next) else ListsKeys(app).flip()
    }

    override fun release() {
        app.faults.checkRelease("login")
    }
}

/** `lists`: the user's lists, and the guard of the area: every entry checks the session (R8). */
class ListsPresenter(app: TodoApp) : AbstractCubePresenter<TodoApp, ListsScope>(app, ListsScope()) {

    private var ownerSlot: ScopeSlot? = null

    private val contentSlot = ScopeSlot { scope.content = it }

    init {
        scope.onOpenList = actionOf { openList(it) }
    }

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        if (!app.session.isValid(app.clock.now)) {
            LoginKeys(app, intent).apply { next = app.targetAddress(intent) }.flip()
            return false
        }

        val keys = ListsKeys(app, intent)
        ownerSlot = keys.parentSlot
        if (initialization) {
            scope.lists = app.server.lists().map { "${it.id}:${it.name}" }
        }
        ownerSlot!!.setScope(scope)
        if (deepest) {
            scope.content = null
        } else {
            keys.parentSlot = contentSlot
        }
        app.faults.checkApply("lists")
        return true
    }

    private suspend fun openList(listId: String) {
        ListKeys(app).apply {
            this.listId = listId
            filter = ListKeys.ALL
        }.flip()
    }

    override fun release() {
        app.faults.checkRelease("lists")
    }
}

/** `todo?ls-id=…&td-id=…`: the detail of a todo, a dialog over the list. */
class TodoPresenter(app: TodoApp) : AbstractCubePresenter<TodoApp, TodoScope>(app, TodoScope()) {

    private var ownerSlot: ScopeSlot? = null

    init {
        scope.onClose = action { close() }
    }

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        val keys = TodoKeys(app, intent)
        ownerSlot = keys.parentSlot
        val todo = app.server.fetchTodo(keys.listId!!, keys.todoId!!)
        scope.todoId = todo.id
        scope.title = todo.title
        ownerSlot!!.setScope(scope)
        app.faults.checkApply("todo")
        return true
    }

    override fun publishParameters(intent: CubeIntent) {
        TodoKeys(app, intent).todoId = scope.todoId
    }

    private suspend fun close() {
        ListKeys(app).flip()
    }

    override fun release() {
        app.faults.checkRelease("todo")
    }
}
