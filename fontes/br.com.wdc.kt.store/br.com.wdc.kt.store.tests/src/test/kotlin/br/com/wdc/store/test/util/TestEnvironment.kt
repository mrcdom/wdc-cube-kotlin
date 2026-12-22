package br.com.wdc.store.test.util

import br.com.wdc.framework.api.security.CryptoProvider
import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.store.domain.purchaseitem.PurchaseItemRepository
import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.persistence.StoreRepositoryBootstrap
import br.com.wdc.store.persistence.repository.product.ProductImageCache
import br.com.wdc.store.persistence.security.SessionEvents
import br.com.wdc.store.scripts.sgbd.DBCreate
import java.nio.file.Paths

class TestEnvironment(
    private val dbName: String = "wedocode-store",
    /**
     * The key of the authentication service: security is always on, as in the backend, so a sign-in goes through it and
     * the actions have a caller.
     */
    private val jwtSecret: String = TEST_JWT_SECRET,
    /** How the instances tell each other of the sessions that end; `null` = by the database's kind (as the backend). */
    private val sessionEvents: SessionEvents? = null,
    /** What goes between the repositories and the database: a test that makes the database fail wraps it here. */
    private val wrapDataSource: (javax.sql.DataSource) -> javax.sql.DataSource = { it },
) : StoreTestEnvironment {

    private lateinit var database: TestDatabase
    private lateinit var executor: ScheduledExecutorForTest
    private val cleanUp = Defer()

    override lateinit var userRepo: UserRepository; private set
    override lateinit var productRepo: ProductRepository; private set
    override lateinit var purchaseRepo: PurchaseRepository; private set
    override lateinit var purchaseItemRepo: PurchaseItemRepository; private set

    override fun start() {
        executor = ScheduledExecutorForTestAsync()

        JsonInputFactory.installCommon()
        JsonOutputFactory.installCommon()

        database = TestDatabase.open(dbName)
        val ds = wrapDataSource(database.dataSource)

        val basePath = Paths.get("work")
        StoreConfig.Internals.setWorkDir(basePath)
        StoreConfig.Internals.setConfigDir(basePath.resolve("config"))
        StoreConfig.Internals.setDataDir(basePath.resolve("data"))
        StoreConfig.Internals.setLogDir(basePath.resolve("log"))
        StoreConfig.Internals.setTmpDir(basePath.resolve("tmp"))
        ScheduledExecutor.BEAN.set(executor)
        // the sign-in's SCRAM exchange is computed in the presentation, with the platform's crypto
        CryptoProvider.BEAN.set(JceCryptoProvider())
        StoreRepositoryBootstrap.initialize(ds, dialect = database.dialect, cleanUp = cleanUp)
        StoreRepositoryBootstrap.initializeSecurity(jwtSecret, cleanUp = cleanUp, events = sessionEvents)

        userRepo = UserRepository.BEAN.get()
        productRepo = ProductRepository.BEAN.get()
        purchaseRepo = PurchaseRepository.BEAN.get()
        purchaseItemRepo = PurchaseItemRepository.BEAN.get()
    }

    override fun stop() {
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

/** The JWT secret of the tests: long enough for the rule the backend applies, and known to be no secret. */
const val TEST_JWT_SECRET = "test-secret-with-enough-length-0123456789"
