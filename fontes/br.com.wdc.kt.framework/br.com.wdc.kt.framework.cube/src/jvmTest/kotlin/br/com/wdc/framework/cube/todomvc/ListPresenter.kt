package br.com.wdc.framework.cube.todomvc

import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.Action
import br.com.wdc.framework.cube.ActionOf
import br.com.wdc.framework.cube.ActionOf2
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.framework.cube.todomvc.ListScope.ConfirmScope
import br.com.wdc.framework.cube.todomvc.ListScope.TodoRowScope
import br.com.wdc.framework.cube.todomvc.support.FakeClock
import br.com.wdc.framework.cube.todomvc.support.FakeServer.Push
import br.com.wdc.framework.cube.todomvc.support.FakeServer.TodoData
import kotlinx.coroutines.CompletableDeferred

/**
 * `list?ls-id=…&ls-filter=…`: the same presenter serves every list. Switching lists shows the list at once with a
 * skeleton and loads the todos without holding the navigation (R1).
 *
 * The list it shows is in the scope ([ListScope.listId]), so a failed navigation brings it back with the rest; what
 * lives outside the fields (the timers, the subscription, the load) starts and stops once the navigation is accepted
 * ([TodoApp.afterCommit]).
 */
class ListPresenter(app: TodoApp) : AbstractCubePresenter<TodoApp, ListScope>(app, ListScope()) {

    private var ownerSlot: ScopeSlot? = null

    private val detailSlot = ScopeSlot { scope.detail = it }

    private val confirmDialog = ConfirmScope()

    private var clockTimer: FakeClock.Timer? = null

    private val rowTimers = HashMap<Long, FakeClock.Timer>()

    private var unsubscribe: () -> Unit = {}

    private var pendingAnswer: CompletableDeferred<Boolean>? = null

    private val onLoaded: ActionOf2<Long, List<TodoData>> = actionOf2 { token, todos -> loaded(token, todos) }
    private val onPushed: ActionOf<Push> = actionOf { pushed(it) }
    private val onClockTick: Action = action { tick() }

    init {
        scope.onAdd = action { addTodo() }
        scope.onSave = action { save() }
        scope.onFilter = actionOf { changeFilter(it) }
        scope.onOpenTodo = actionOf { openTodo(it) }
        confirmDialog.onAnswer = actionOf { answer(it) }
    }

    // :: Navigation

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        val keys = ListKeys(app, intent)
        ownerSlot = keys.parentSlot

        if (initialization) {
            app.afterCommit { unsubscribe = app.server.subscribe { onPushed(it) } }
        }

        val listId = keys.listId
        if (listId == null || app.server.listInfo(listId) == null) {
            ListsKeys(app, intent).flip()
            return false
        }

        if (listId != scope.listId) {
            openList(listId)
        }
        scope.filter = keys.filter

        ownerSlot!!.setScope(scope)
        if (deepest) {
            scope.detail = null
        } else {
            keys.parentSlot = detailSlot
        }
        app.faults.checkApply("list")
        return true
    }

    override fun publishParameters(intent: CubeIntent) {
        ListKeys(app, intent).apply {
            listId = scope.listId
            filter = scope.filter
        }
    }

    private fun openList(listId: String) {
        val info = app.server.listInfo(listId)!!
        scope.listId = listId
        scope.name = info.name
        scope.sprint = info.sprint
        scope.newTodoText = ""
        scope.confirm = null
        val tags = ArrayList<String>()
        if (info.sprint) {
            tags += "sprint"
        }
        if (info.shared) {
            tags += "shared"
            app.notice("List ${info.name} is shared: others may change it")
        }
        scope.tags = tags
        syncRows(emptyList())
        scope.loading = true
        updateClock()

        // a token never given before: one brought back by a failed navigation is not given again
        val token = app.nextLoadToken()
        scope.loadToken = token
        val load = { app.server.loadTodos(listId) { todos -> onLoaded(token, todos) } }
        if (app.loadsAtOnce) {
            load()
        } else {
            app.afterCommit(load)
        }
    }

    override fun release() {
        unsubscribe()
        clockTimer?.cancel()
        clockTimer = null
        rowTimers.values.forEach { it.cancel() }
        rowTimers.clear()
        pendingAnswer?.complete(false) // the dialog leaves with the list: the delete is cancelled
        app.faults.checkRelease("list")
    }

    // :: Derived state (R10)

    override fun commitComputedState() {
        val rows = scope.rows
        val remaining = rows.count { !it.done }
        scope.remaining = remaining
        scope.hasCompleted = remaining < rows.size
    }

    // :: Load (R1)

    private fun loaded(token: Long, todos: List<TodoData>) {
        if (token != scope.loadToken) {
            return // the answer of a load the list no longer waits for
        }
        syncRows(todos)
        scope.loading = false
    }

    /**
     * The rows of [todos]: the row of a todo already shown is kept; a row that leaves stops its countdown, and a new
     * one starts it, once the navigation (if one runs) is accepted.
     */
    private fun syncRows(todos: List<TodoData>) {
        val byId = HashMap<Long, TodoRowScope>()
        for (row in scope.rows) {
            byId[row.id] = row
        }
        val rows = ArrayList<TodoRowScope>()
        for (todo in todos) {
            val row = byId.remove(todo.id) ?: newRow(todo.id)
            row.title = todo.title
            row.done = todo.done
            row.dueAt = todo.dueAt
            rows += row
        }
        scope.rows = rows
        for (row in rows) {
            if (row.dueAt != null) {
                countdown(row)
            }
        }
        app.timers {
            for (row in rows) {
                if (row.dueAt != null && row.id !in rowTimers) {
                    rowTimers[row.id] = app.clock.every(1000, rowTick(row))
                }
            }
            for (left in byId.values) {
                rowTimers.remove(left.id)?.cancel()
            }
        }
    }

    private fun newRow(id: Long): TodoRowScope {
        val row = TodoRowScope(id)
        row.onToggle = action { toggle(row) }
        row.onDelete = action { delete(row) }
        return row
    }

    // :: Row countdown (R7)

    private fun rowTick(row: TodoRowScope): suspend () -> Unit {
        val tick = action { countdown(row) }
        return { tick() }
    }

    private fun countdown(row: TodoRowScope) {
        val left = maxOf(0, (row.dueAt!! - app.clock.now) / 1000)
        row.countdown = "${left}s"
    }

    /** How many rows have a countdown running: the test reads the presenter's own state. */
    fun rowTimersRunning(): Int = rowTimers.values.count { it.isActive }

    // :: Sprint clock (R3)

    /** Shows the clock on a sprint list; the timer starts or stops once the navigation is accepted. */
    private fun updateClock() {
        val sprint = scope.sprint
        if (sprint) {
            tick()
        } else {
            scope.clock = null
        }
        app.timers {
            val timer = clockTimer
            if (sprint && timer == null) {
                clockTimer = app.clock.every(1000) { onClockTick() }
            } else if (!sprint && timer != null) {
                timer.cancel()
                clockTimer = null
            }
        }
    }

    private fun tick() {
        scope.clock = "t=${app.clock.now / 1000}s"
    }

    fun clockRunning(): Boolean = clockTimer?.isActive == true

    // :: Actions

    private fun addTodo() {
        val text = scope.newTodoText
        if (text.isBlank()) {
            return
        }
        val listId = scope.listId!!
        app.server.addTodo(listId, text.trim())
        scope.newTodoText = ""
        syncRows(app.server.todosOf(listId))
    }

    private suspend fun save() {
        scope.saving = true
        try {
            app.server.saveList(scope.listId!!)
        } finally {
            scope.saving = false
        }
    }

    private suspend fun changeFilter(filter: String) {
        ListKeys(app).apply { this.filter = filter }.flip()
    }

    private suspend fun openTodo(todoId: Long) {
        TodoKeys(app).apply { this.todoId = todoId }.flip()
    }

    private fun toggle(row: TodoRowScope) {
        row.done = !row.done
    }

    /** Asks "are you sure?" and waits for the answer, which comes from the click on the dialog (R5). */
    private suspend fun delete(row: TodoRowScope) {
        val answer = CompletableDeferred<Boolean>()
        pendingAnswer = answer
        scope.confirm = confirmDialog
        confirmDialog.message = "Delete \"${row.title}\"?"
        val confirmed = app.await(answer) // the others run meanwhile: the click that answers, Back
        pendingAnswer = null
        scope.confirm = null
        if (confirmed) {
            val listId = scope.listId!!
            app.server.deleteTodo(listId, row.id)
            syncRows(app.server.todosOf(listId))
        }
    }

    private fun answer(confirmed: Boolean) {
        pendingAnswer?.complete(confirmed)
    }

    fun pendingAnswer(): CompletableDeferred<Boolean>? = pendingAnswer

    /** Another user changed a todo (R6). */
    private fun pushed(push: Push) {
        if (push.listId != scope.listId || scope.loading) {
            return // the load in progress brings it
        }
        val todos = ArrayList<TodoData>()
        for (row in scope.rows) {
            if (row.id != push.todo.id) {
                todos += TodoData(row.id, row.title!!, row.done, row.dueAt)
            }
        }
        todos += push.todo
        syncRows(todos)
    }
}
