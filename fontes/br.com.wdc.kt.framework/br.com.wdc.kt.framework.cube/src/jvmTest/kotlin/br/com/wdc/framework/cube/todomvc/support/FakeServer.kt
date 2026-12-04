package br.com.wdc.framework.cube.todomvc.support

/**
 * The server and the network, faked. A load ([loadTodos]) is asynchronous: it waits until the test answers it
 * ([respond]), so a test decides when each answer arrives. The other calls answer at once, and a test makes one slow
 * by arming a [Gate] for it. Pushes ([push]) reach the subscribers in the coroutine that pushes.
 */
class FakeServer {

    data class ListData(val id: String, val name: String, val sprint: Boolean, val shared: Boolean)

    data class TodoData(val id: Long, val title: String, val done: Boolean, val dueAt: Long?) {
        fun withDone(value: Boolean): TodoData = copy(done = value)
    }

    /** Another user added or changed a todo (already applied on the server). */
    data class Push(val listId: String, val todo: TodoData)

    private class PendingLoad(val listId: String, val callback: suspend (List<TodoData>) -> Unit)

    private val lists = LinkedHashMap<String, ListData>()
    private val todos = HashMap<String, MutableList<TodoData>>()
    private var lastTodoId = 100L

    private val pending = ArrayList<PendingLoad>()
    private val gates = HashMap<String, Gate>()
    private val subscribers = ArrayList<suspend (Push) -> Unit>()
    private val calls = HashMap<String, Int>()

    /** The network is down: every call fails, as a request that never reaches the server. */
    var down = false

    // :: Data

    fun addList(id: String, name: String, sprint: Boolean, shared: Boolean) {
        lists[id] = ListData(id, name, sprint, shared)
        todos[id] = ArrayList()
    }

    fun seed(listId: String, id: Long, title: String, done: Boolean, dueAt: Long?): TodoData {
        val todo = TodoData(id, title, done, dueAt)
        todos.getValue(listId) += todo
        lastTodoId = maxOf(lastTodoId, id)
        return todo
    }

    fun lists(): List<ListData> {
        checkUp()
        return lists.values.toList()
    }

    fun listInfo(listId: String): ListData? {
        count("listInfo")
        checkUp()
        return lists[listId]
    }

    fun todosOf(listId: String): List<TodoData> = todos.getValue(listId).toList()

    // :: Asynchronous load

    /** Asks for the todos of a list; [callback] gets them when the test answers. */
    fun loadTodos(listId: String, callback: suspend (List<TodoData>) -> Unit) {
        count("loadTodos")
        checkUp()
        pending += PendingLoad(listId, callback)
    }

    /** Answers the oldest load of [listId] still waiting, in the calling coroutine, with the data of now. */
    suspend fun respond(listId: String) {
        val load = pending.firstOrNull { it.listId == listId } ?: throw AssertionError("no load of $listId is waiting")
        pending.remove(load)
        load.callback(todosOf(listId))
    }

    /** Answers every load waiting, oldest first. */
    suspend fun respondAll() {
        while (pending.isNotEmpty()) respond(pending[0].listId)
    }

    fun pendingLoads(listId: String): Int = pending.count { it.listId == listId }

    // :: Calls that answer at once, unless a gate holds them

    /** The next call named [call] stops at the gate until the test opens it. */
    fun arm(call: String): Gate = Gate().also { gates[call] = it }

    suspend fun fetchTodo(listId: String, id: Long): TodoData {
        pass("fetchTodo")
        checkUp()
        return todos.getValue(listId).firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("no todo $id in $listId")
    }

    fun addTodo(listId: String, title: String): TodoData {
        count("addTodo")
        val todo = TodoData(++lastTodoId, title, false, null)
        todos.getValue(listId) += todo
        return todo
    }

    fun deleteTodo(listId: String, id: Long) {
        count("deleteTodo")
        todos.getValue(listId).removeAll { it.id == id }
    }

    suspend fun saveList(@Suppress("UNUSED_PARAMETER") listId: String) {
        pass("saveList")
    }

    fun calls(call: String): Int = calls[call] ?: 0

    private suspend fun pass(call: String) {
        count(call)
        gates.remove(call)?.pass()
    }

    private fun checkUp() {
        check(!down) { "network down" }
    }

    private fun count(call: String) {
        calls.merge(call, 1, Int::plus)
    }

    // :: Push

    fun subscribe(subscriber: suspend (Push) -> Unit): () -> Unit {
        subscribers += subscriber
        return { subscribers.remove(subscriber) }
    }

    fun subscribers(): Int = subscribers.size

    /** Another user changes a todo: the server applies it, then tells every subscriber, in the calling coroutine. */
    suspend fun push(listId: String, todo: TodoData) {
        val list = todos.getValue(listId)
        list.removeAll { it.id == todo.id }
        list += todo
        val push = Push(listId, todo)
        for (subscriber in subscribers.toList()) subscriber(push)
    }
}
