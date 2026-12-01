package br.com.wdc.store.test.fault

import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.sql.CallableStatement
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.SQLTransientConnectionException
import java.sql.Statement
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource

/**
 * A [DataSource] that fails where a database fails: once [armed][failAt], the n-th JDBC operation — getting a
 * connection, preparing or running a statement, committing, rolling back, switching autocommit — throws an
 * `SQLException` instead of reaching the database. It counts the connections handed out and not yet closed, so a test
 * can tell one was leaked.
 */
class FaultyDataSource(private val delegate: DataSource) : DataSource by delegate {

    enum class Point { CONNECT, PREPARE, EXECUTE, COMMIT, ROLLBACK, AUTOCOMMIT }

    private val open = AtomicInteger()

    /** Operations left before the failure; negative when disarmed. */
    private val countdown = AtomicInteger(-1)
    private val trace = Collections.synchronizedList(ArrayList<String>())

    /** The [n]-th operation from now (0 = the next one) fails, once. */
    fun failAt(n: Int) {
        trace.clear()
        countdown.set(n)
    }

    fun disarm() = countdown.set(-1)

    /** Connections handed out and not closed yet. */
    fun open(): Int = open.get()

    /** The operations since [failAt], the failed one marked. */
    fun trace(): List<String> = synchronized(trace) { trace.toList() }

    private fun step(point: Point, detail: String) {
        val left = countdown.getAndUpdate { if (it >= 0) it - 1 else it }
        if (left == 0) {
            trace += "$point $detail <- FAILS"
            throw SQLTransientConnectionException("injected failure at $point", "08006")
        }
        if (left > 0) trace += "$point $detail"
    }

    override fun getConnection(): Connection {
        step(Point.CONNECT, "")
        return wrap(delegate.connection)
    }

    override fun getConnection(username: String?, password: String?): Connection {
        step(Point.CONNECT, "")
        return wrap(delegate.getConnection(username, password))
    }

    private fun wrap(connection: Connection): Connection {
        open.incrementAndGet()
        val closed = AtomicBoolean()
        val handler = InvocationHandler { _, method, args ->
            when (method.name) {
                "prepareStatement", "prepareCall", "createStatement" -> {
                    val sql = args?.firstOrNull()?.let(::firstWords) ?: ""
                    step(Point.PREPARE, sql)
                    return@InvocationHandler wrapStatement(invoke(connection, method, args) as Statement, sql)
                }
                "commit" -> step(Point.COMMIT, "")
                "rollback" -> step(Point.ROLLBACK, "")
                "setAutoCommit" -> step(Point.AUTOCOMMIT, args!![0].toString())
                "close" -> if (closed.compareAndSet(false, true)) open.decrementAndGet()
            }
            invoke(connection, method, args)
        }
        return Proxy.newProxyInstance(Connection::class.java.classLoader, arrayOf(Connection::class.java), handler) as Connection
    }

    private fun wrapStatement(statement: Statement, sql: String): Statement {
        val type = when (statement) {
            is CallableStatement -> CallableStatement::class.java
            is PreparedStatement -> PreparedStatement::class.java
            else -> Statement::class.java
        }
        val handler = InvocationHandler { _, method, args ->
            if (method.name.startsWith("execute")) step(Point.EXECUTE, sql)
            invoke(statement, method, args)
        }
        return Proxy.newProxyInstance(Statement::class.java.classLoader, arrayOf(type), handler) as Statement
    }

    private fun invoke(target: Any, method: Method, args: Array<out Any?>?): Any? = try {
        method.invoke(target, *(args ?: emptyArray()))
    } catch (e: InvocationTargetException) {
        throw e.cause ?: e
    }

    private fun firstWords(sql: Any?): String {
        val text = sql.toString().trim()
        return if (text.length > 40) text.substring(0, 40) + "…" else text
    }
}
