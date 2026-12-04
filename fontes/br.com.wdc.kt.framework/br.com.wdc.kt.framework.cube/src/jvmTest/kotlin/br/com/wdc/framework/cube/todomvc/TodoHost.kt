package br.com.wdc.framework.cube.todomvc

import br.com.wdc.framework.cube.Action
import br.com.wdc.framework.cube.ActionOf
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.framework.cube.Scope
import kotlinx.coroutines.CancellationException

/**
 * The browser, emulated: the address bar and its history, the events of the user and the paint. Each event the user
 * makes (an address, Back, a click) enters as an action of the application ([TodoApp.runAction]), as a host does; the
 * paint runs after it, the derived state first (`commitComputedState`). Drawing a scope installs its updater, which
 * counts the redraws asked for.
 *
 * Every event is a suspending call: a test runs a second event while the first one waits by launching it in a
 * coroutine of its own.
 */
class TodoHost(val app: TodoApp) {

    private val entries = ArrayList<String>()
    private var index = -1
    private var historyNavigation = false

    /** What reached the host: failures of navigations and actions the guard did not take. */
    val failures = ArrayList<Throwable>()

    private var redrawCount = 0
    private val updater: () -> Unit = { redrawCount++ }

    /** What the last paint showed. */
    var screen: String = ""
        private set

    init {
        app.historyListener = ::historyChanged
    }

    // :: The user's events

    /**
     * The page opens on an address. When that first navigation fails nothing was composed before it, so nothing comes
     * back: the host goes to the root instead, which goes on to the lists (or to the login).
     */
    suspend fun start(address: String) {
        open(address)
        if (app.currentPlace == null) {
            enter { app.flip(CubeTreePlace.ROOT, CubeIntent()) }
        }
    }

    /** The user types an address. */
    suspend fun open(address: String) {
        enter { app.flip(address) }
    }

    /** The browser's Back: the address changes first; a navigation that fails puts the browser back where it was. */
    suspend fun back() {
        enter {
            if (index > 0) {
                index--
                historyNavigation = true
                try {
                    app.flip(entries[index])
                } catch (failure: Throwable) {
                    index++
                    throw failure
                } finally {
                    historyNavigation = false
                }
            }
        }
    }

    suspend fun click(action: Action) {
        catching { action() }
        app.runAction { paint() }
    }

    suspend fun <T> click(action: ActionOf<T>, value: T) {
        catching { action(value) }
        app.runAction { paint() }
    }

    /** The user types in the new todo field: the view mirrors it in the scope, with no redraw (R4). */
    fun type(text: String) {
        val scope = app.listPresenter()!!.scope
        scope.setSilently(scope::newTodoText, text)
    }

    private suspend fun enter(body: suspend () -> Unit) {
        catching {
            app.runAction {
                try {
                    body()
                } finally {
                    paint()
                }
            }
        }
    }

    private suspend fun catching(event: suspend () -> Unit) {
        try {
            event()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            failures += failure
        }
    }

    // :: The address bar

    private fun historyChanged() {
        if (historyNavigation || app.currentPlace == null) {
            return
        }
        val address = address(app.newIntent())
        if (index >= 0 && entries[index] == address) {
            return
        }
        while (entries.size > index + 1) {
            entries.removeAt(entries.size - 1)
        }
        entries += address
        index++
    }

    fun url(): String = if (index >= 0) entries[index] else ""

    fun history(): List<String> = entries.toList()

    // :: The paint

    private fun paint() {
        app.commitComputedState()
        screen = render()
    }

    /** A frame painted while an action runs (a browser paints between the awaits of a slow action). */
    fun frame(): String = render()

    /** Paints again, as after an event: the answer of a load arrived, a timer ticked. */
    suspend fun refresh() {
        app.runAction { paint() }
    }

    fun redraws(): Int = redrawCount

    private fun render(): String {
        val frame = app.scope
        val out = StringBuilder()
        draw(frame)
        frame.notice?.let { out.append("notice#").append(frame.noticeSeq).append(": ").append(it).append('\n') }
        if (frame.errorSeq > 0) {
            out.append("errors: ").append(frame.errorSeq).append('\n')
        }
        when (val content = frame.content) {
            null -> out.append("(blank)\n")
            is LoginScope -> {
                draw(content)
                out.append("login next=").append(content.next).append('\n')
            }
            is ListsScope -> {
                draw(content)
                out.append("lists ").append(content.lists).append('\n')
                val list = content.content
                if (list is ListScope) renderList(list, out) else out.append("  (pick a list)\n")
            }
        }
        return out.toString()
    }

    private fun renderList(list: ListScope, out: StringBuilder) {
        draw(list)
        out.append("  list ").append(list.listId).append(' ').append(list.name).append(" filter=").append(list.filter)
        if (list.loading) out.append(" [skeleton]")
        if (list.saving) out.append(" saving...")
        list.clock?.let { out.append(" clock=").append(it) }
        if (list.tags.isNotEmpty()) out.append(" tags=").append(list.tags)
        out.append('\n')
        val filter = list.filter
        for (row in list.rows) {
            draw(row)
            val done = row.done
            if (filter == ListKeys.ACTIVE && done || filter == ListKeys.COMPLETED && !done) continue
            out.append("    [").append(if (done) 'x' else ' ').append("] ").append(row.title)
            row.countdown?.let { out.append(" (").append(it).append(')') }
            out.append('\n')
        }
        out.append("    ").append(list.remaining).append(" items left")
        if (list.hasCompleted) out.append(" | clear completed")
        out.append('\n')
        list.confirm?.let { confirm ->
            draw(confirm)
            out.append("  confirm: ").append(confirm.message).append('\n')
        }
        (list.detail as? TodoScope)?.let { todo ->
            draw(todo)
            out.append("  detail #").append(todo.todoId).append(' ').append(todo.title).append('\n')
        }
    }

    private fun draw(scope: Scope) {
        scope.setUpdater(updater)
    }

    private companion object {
        /** The place and its parameters, in the order of their names. */
        fun address(intent: CubeIntent): String {
            val text = intent.toString()
            val place = text.substringBefore('?')
            val query = text.substringAfter('?', "")
            if (query.isEmpty()) return place
            return place + "?" + query.split('&').sorted().joinToString("&")
        }
    }
}
