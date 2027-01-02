package br.com.wdc.store.test.service

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAnswer
import br.com.wdc.framework.api.ApiTransport
import br.com.wdc.store.api.client.OkHttpTransport
import br.com.wdc.store.test.util.TestSession
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.sql.Connection
import java.util.concurrent.CopyOnWriteArrayList
import javax.sql.DataSource
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.store.api.product.ProductImageUpdate
import br.com.wdc.store.api.product.ProductImageUpdate.Step
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TEST_JWT_SECRET
import br.com.wdc.store.test.util.TestEnvironmentExtension
import br.com.wdc.store.test.util.inRealTime
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * A product's image changed over REST as a task: asked with `Prefer: respond-async`, the change answers `202` with the
 * task to follow under `/api/tasks`, which carries the step the server reached and then the answer. The task is its
 * owner's: another user, or the same user from another client, does not find it.
 */
class ProductImageTaskRestTest {

    companion object {
        /** The writes of an image take a while here: long enough for a look at the task to see it saving. */
        private val env = RestTestEnvironment(
            "wedocode-store-rest-image-task", jwtSecret = TEST_JWT_SECRET, wrapDataSource = ::slowImageWrites,
        )

        private const val SAVING_TAKES_MS = 600L

        /** A data source whose statements that write a product's image wait [SAVING_TAKES_MS] before they run. */
        private fun slowImageWrites(delegate: DataSource): DataSource = object : DataSource by delegate {
            override fun getConnection(): Connection = slow(delegate.connection)

            override fun getConnection(username: String?, password: String?): Connection =
                slow(delegate.getConnection(username, password))

            private fun slow(connection: Connection): Connection {
                val handler = InvocationHandler { _, method, args ->
                    val sql = args?.firstOrNull()?.toString()?.uppercase().orEmpty()
                    if (method.name == "prepareStatement" && "UPDATE" in sql && "IMAGE" in sql) {
                        Thread.sleep(SAVING_TAKES_MS)
                    }
                    try {
                        method.invoke(connection, *(args ?: emptyArray()))
                    } catch (e: InvocationTargetException) {
                        throw e.cause ?: e
                    }
                }
                val loader = Connection::class.java.classLoader
                return Proxy.newProxyInstance(loader, arrayOf(Connection::class.java), handler) as Connection
            }
        }

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private val PNG =
            byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 1)
        private val HTTP: HttpClient = HttpClient.newHttpClient()
    }

    private fun tokenOf(userName: String): String {
        env.loginAs(userName)
        return env.session!!.accessToken!!.also { env.logout() }
    }

    private fun send(builder: HttpRequest.Builder, token: String, client: String): HttpResponse<String> =
        HTTP.send(
            builder.header("Authorization", "Bearer $token").header(Api.CLIENT_ID_HEADER, client).build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    private fun uri(path: String) = URI.create("http://127.0.0.1:${env.port}$path")

    private fun follow(location: String, token: String, client: String) =
        send(HttpRequest.newBuilder(uri(location)).GET(), token, client)

    /** A transport that notes each request it sends, and the status it got. */
    private class Noting(private val inner: ApiTransport) : ApiTransport by inner {
        val calls = CopyOnWriteArrayList<String>()

        override suspend fun send(method: String, path: String, headers: Map<String, String>, body: ByteArray?): ApiAnswer =
            inner.send(method, path, headers, body).also { answer ->
                val task = if (headers[Api.PREFER_HEADER] == Api.RESPOND_ASYNC) " (task)" else ""
                calls += "$method $path$task -> ${answer.status}"
            }
    }

    @Test
    fun theRunner_followsTheTask_andHandsOverTheSteps() = runTest {
        val transport = Noting(OkHttpTransport("http://127.0.0.1:${env.port}"))
        val session = TestSession(transport)
        checkNotNull(session.signIn("admin"))
        val steps = mutableListOf<Step>()
        // the runner's waits between two looks are real, as the server's work is
        inRealTime { session.actions.run(ProductImageUpdate(DBReset.FLASH_DRIVE_2GB_ID, PNG), ProgressSink { steps += it }) }
        assertArrayEquals(PNG, env.productRepo.fetchImage(DBReset.FLASH_DRIVE_2GB_ID))

        val calls = transport.calls.filter { "/image" in it || Api.TASKS_ROUTE in it }
        assertTrue(calls.first().endsWith("(task) -> 202"), "it asked for a task: $calls")
        assertTrue(calls.drop(1).any { it.startsWith("GET /api${Api.TASKS_ROUTE}/") }, "and followed it: $calls")
        // the save takes a while: a look sees it; a step that came and went between two looks is merged away
        assertTrue(Step.SAVING in steps, "the steps the looks saw: $steps")
        assertEquals(steps.distinct().sorted(), steps, "each step once, in order")
    }

    @Test
    fun aRequestThatPrefersATask_isAnswered202_andTheTaskIsItsOwners() {
        val token = tokenOf("admin")
        val body = """{"image":"${Base64.getEncoder().encodeToString(PNG)}"}"""
        val started = send(
            HttpRequest.newBuilder(uri("/api/products/${DBReset.WILSON_BALL_ID}/image"))
                .header("Content-Type", "application/json").header(Api.PREFER_HEADER, Api.RESPOND_ASYNC)
                .header(Api.REQUEST_ID_HEADER, "image-task-1")
                .PUT(HttpRequest.BodyPublishers.ofString(body)),
            token, "client-a",
        )
        assertEquals(202, started.statusCode(), started.body())
        assertEquals(Api.RESPOND_ASYNC, started.headers().firstValue("Preference-Applied").orElse(null))
        val location = started.headers().firstValue("Location").orElseThrow()
        val id = JsonParser.parseString(started.body()).asJsonObject["task"].asString
        assertEquals("/api/tasks/$id", location)

        // the same user from another client, and another user, find no task
        assertEquals(404, follow(location, token, "client-b").statusCode())
        assertEquals(404, follow(location, tokenOf("jdoe"), "client-a").statusCode())

        var answer = follow(location, token, "client-a")
        val deadline = System.nanoTime() + 10_000_000_000L
        while (answer.statusCode() == 202 && System.nanoTime() < deadline) {
            Thread.sleep(20)
            answer = follow(location, token, "client-a")
        }
        assertEquals(204, answer.statusCode(), answer.body())
        assertArrayEquals(PNG, runBlocking { env.productRepo.fetchImage(DBReset.WILSON_BALL_ID) })

        // done and read, it is dropped when its owner says so
        assertEquals(204, send(HttpRequest.newBuilder(uri(location)).DELETE(), token, "client-a").statusCode())
        assertEquals(404, follow(location, token, "client-a").statusCode())
    }
}
