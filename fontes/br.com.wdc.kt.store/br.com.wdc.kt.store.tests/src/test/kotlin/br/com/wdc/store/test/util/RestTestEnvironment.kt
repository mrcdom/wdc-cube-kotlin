package br.com.wdc.store.test.util

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.framework.api.security.CryptoProvider
import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.log.Slf4jLogFactory
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.api.server.ApiTasks
import br.com.wdc.store.api.client.OkHttpTransport
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.rest.ImageController
import br.com.wdc.store.api.rest.StoreApiRoutes
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.store.domain.purchaseitem.PurchaseItemRepository
import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.persistence.StoreRepositoryBootstrap
import br.com.wdc.store.persistence.repository.product.ProductImageCache
import br.com.wdc.store.scripts.sgbd.DBCreate
import com.google.gson.Gson
import io.javalin.Javalin
import io.javalin.json.JsonMapper
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.lang.reflect.Type
import java.nio.file.Paths
import kotlinx.coroutines.runBlocking

/**
 * Test environment that starts an in-process Javalin serving what the server serves over HTTP — the actions and the
 * products' images ([StoreApiRoutes]) — over the persistence layer (H2 + JDBC repositories), always with security on.
 *
 * A test talks to it as a client does: through the actions, signed in ([actionsAs], [loginAs]) or not
 * ([anonymousActions]), or by plain HTTP on [port]. The repositories it exposes are the server's own, in process: to
 * arrange the data a test needs, and to check what a call wrote.
 */
class RestTestEnvironment(
    private val dbName: String = "wedocode-store-rest-test",
    /** The server's secret: it signs the tokens. The server always runs with one. */
    private val jwtSecret: String = "rest-test-environment-secret-0123456789",
    /** What goes between the server and the database: a test that makes the database fail wraps it here. */
    private val wrapDataSource: (javax.sql.DataSource) -> javax.sql.DataSource = { it },
) : StoreTestEnvironment {


    private lateinit var database: TestDatabase

    /** The database of this environment, for a test that plays a second backend instance on it. */
    val dataSource: javax.sql.DataSource get() = database.dataSource
    private lateinit var executor: ScheduledExecutorForTest
    private val cleanUp = Defer()
    private lateinit var javalin: Javalin

    override lateinit var userRepo: UserRepository; private set
    override lateinit var productRepo: ProductRepository; private set
    override lateinit var purchaseRepo: PurchaseRepository; private set
    override lateinit var purchaseItemRepo: PurchaseItemRepository; private set

    var port: Int = 0
        private set

    /** The client transport [loginAs]'s session goes over; the session's own runner carries its token ([TestSession.actions]). */
    lateinit var transport: OkHttpTransport; private set

    /** Authenticates the client as the given user (the demo seed password is the login itself). */
    fun loginAs(userName: String, password: String = userName) {
        val session = TestSession(transport)
        runBlocking { session.signIn(userName, password) }
            ?: throw ApiException(Api.Error.SESSION_EXPIRED, "Invalid credentials for $userName")
        this.session = session
    }

    /**
     * The server's actions over HTTP, for a client of its own signed in as [userName] (the demo seed password is the
     * login itself): the caller is the one its token names. Needs the environment's security (a JWT secret).
     */
    fun actionsAs(userName: String, password: String = userName): ActionRunner {
        val transport = OkHttpTransport("http://127.0.0.1:$port")
        val session = TestSession(transport)
        runBlocking { session.signIn(userName, password) }
            ?: throw ApiException(Api.Error.SESSION_EXPIRED, "Invalid credentials for $userName")
        return session.actions
    }

    /** The server's actions over HTTP, for a client with no session: no token. */
    fun anonymousActions(): ActionRunner = HttpActionRunner(OkHttpTransport("http://127.0.0.1:$port"), session = { ApiSession.ANONYMOUS })

    /** The client's session ([loginAs]), or `null` without login. */
    var session: TestSession? = null
        private set

    /** Returns the client to the unauthenticated state (the session is forgotten here, not ended on the server). */
    fun logout() {
        session = null
    }

    override fun start() {
        Log.setFactory(Slf4jLogFactory())
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()

        executor = ScheduledExecutorForTestAsync()

        database = TestDatabase.open(dbName)
        val ds = wrapDataSource(database.dataSource)

        val basePath = Paths.get("work")
        StoreConfig.Internals.setWorkDir(basePath)
        ScheduledExecutor.BEAN.set(executor)
        StoreRepositoryBootstrap.initialize(ds, dialect = database.dialect, cleanUp = cleanUp)
        StoreRepositoryBootstrap.initializeSecurity(jwtSecret, executor, cleanUp = cleanUp)
        // the server's registry, as the backend starts it: each test server counts the sign-ins per address from zero
        val registry = StoreApiImpls.start(cleanUp)

        val tasks = ApiTasks(executor)
        cleanUp.push { tasks.close() }

        // Starts Javalin on a random port
        val gson = Gson()
        val gsonMapper = object : JsonMapper {
            override fun <T : Any> fromJsonString(json: String, targetType: Type): T {
                return gson.fromJson(json, targetType)
            }
            override fun toJsonString(obj: Any, type: Type): String {
                return gson.toJson(obj, type)
            }
            override fun toJsonStream(obj: Any, type: Type): InputStream {
                return ByteArrayInputStream(toJsonString(obj, type).toByteArray())
            }
        }

        javalin = Javalin.create { config ->
            config.jsonMapper(gsonMapper)
            config.http.maxRequestSize = 10_000_000L
            config.routes.exception(Exception::class.java) { e, ctx ->
                System.err.println("REST SERVER EXCEPTION on ${ctx.method()} ${ctx.path()}: ${e.message}")
                e.printStackTrace(System.err)
                ctx.status(500).json(mapOf("error" to (e.message ?: "Internal error")))
            }
            // the server's registry; tasks for the actions that report, as the backend has
            StoreApiRoutes.configure(config, registry = registry, tasks = tasks)
            // the products' images, as the backend serves them
            ImageController.configure(config)
        }.start("127.0.0.1", 0)

        port = javalin.port()

        transport = OkHttpTransport("http://127.0.0.1:$port")
        CryptoProvider.BEAN.set(JceCryptoProvider())

        // the server's own repositories, in process: the HTTP side is the actions'
        userRepo = UserRepository.BEAN.get()
        productRepo = ProductRepository.BEAN.get()
        purchaseRepo = PurchaseRepository.BEAN.get()
        purchaseItemRepo = PurchaseItemRepository.BEAN.get()
    }

    override fun stop() {
        javalin.stop()
        cleanUp.run()
        database.close()
        executor.shutdown()
    }

    override fun resetDatabase() {
        database.dataSource.connection.use { connection ->
            DBCreate().withConnection(connection).withReset().run()
        }
        // the server's image cache is static and keyed by product id, and the ids repeat after a reset
        ProductImageCache.clear()
    }
}
