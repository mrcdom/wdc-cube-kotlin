package br.com.wdc.store.persistence

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.jooq.DataGuard
import br.com.wdc.framework.jooq.TransactionAwareConnectionProvider
import br.com.wdc.framework.persistence.transaction.TransactionServiceImpl
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.store.domain.purchaseitem.PurchaseItemRepository
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.persistence.repository.product.ProductRepositoryImpl
import br.com.wdc.store.persistence.repository.purchase.PurchaseRepositoryImpl
import br.com.wdc.store.persistence.repository.purchaseitem.PurchaseItemRepositoryImpl
import br.com.wdc.store.persistence.repository.user.UserRepositoryImpl
import br.com.wdc.framework.auth.AuthSettings
import br.com.wdc.framework.auth.AuthenticationServiceImpl
import br.com.wdc.framework.auth.SessionEvents
import br.com.wdc.store.domain.security.IntentSignKeys
import br.com.wdc.store.persistence.security.IntentSecretStore
import br.com.wdc.store.persistence.security.PostgresSessionEvents
import br.com.wdc.store.persistence.security.StoreAuthUsers
import br.com.wdc.store.persistence.security.StoreSecurityMeters
import java.time.Duration
import java.sql.Connection
import javax.sql.DataSource
import org.jooq.ConnectionProvider
import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.conf.RenderNameCase
import org.jooq.conf.Settings
import org.jooq.impl.DSL
import org.jooq.impl.DefaultConnectionProvider
import org.jooq.impl.DefaultConfiguration

/**
 * Bootstrap of the Store persistence over jOOQ: binds the module to the DataSource the composition root
 * hands it (backend, tests).
 *
 * [initialize] registers the four repositories; [initializeSecurity], called afterwards and only when a JWT
 * secret is configured, registers the authentication service.
 */
object StoreRepositoryBootstrap {

    /**
     * @param dataSource DataSource **of this module** — used by the `DSLContext` and the `TransactionService`
     * @param logSql     if `true`, jOOQ logs the executed SQL (DEBUG level)
     * @param dialect    database in use ([SQLDialect.H2] or [SQLDialect.POSTGRES])
     * @param cleanUp    receives the action that undoes what was registered here
     */
    /** What [initialize] was given: [initializeSecurity] picks the session events by it. */
    private var dataSource: DataSource? = null
    private var dialect: SQLDialect = SQLDialect.H2

    fun initialize(dataSource: DataSource, logSql: Boolean = false, dialect: SQLDialect = SQLDialect.H2, cleanUp: Defer) {
        this.dataSource = dataSource
        this.dialect = dialect

        // Inside a transaction the queries use the scope's connection; outside one, a standalone one in autocommit.
        StoreDSLContext.BEAN.set(dslOver(TransactionAwareConnectionProvider(dataSource), dialect, logSql))
        StoreTransactions.BEAN.set(TransactionServiceImpl { dataSource })
        UserRepository.BEAN.set(UserRepositoryImpl())
        ProductRepository.BEAN.set(ProductRepositoryImpl())
        PurchaseRepository.BEAN.set(PurchaseRepositoryImpl())
        PurchaseItemRepository.BEAN.set(PurchaseItemRepositoryImpl())

        cleanUp.push {
            UserRepository.BEAN.set(null)
            ProductRepository.BEAN.set(null)
            PurchaseRepository.BEAN.set(null)
            PurchaseItemRepository.BEAN.set(null)
            StoreTransactions.BEAN.set(null)
            StoreDSLContext.BEAN.set(null)
        }
    }

    /**
     * Runs [work] with the Store's repositories writing over [connection], and no other: the seed
     * (`DBReset`) writes the demo data through the same rules as the application (the description's sanitizing, the
     * checks of the password's verifier and of the login), into the database it was handed, which may not be the
     * one [initialize] bound. The context is the work's own ([StoreDSLContext.over]): what runs on another thread
     * meanwhile still writes through the module's. The connection is neither committed nor closed here: it is the
     * caller's.
     */
    fun <T> overConnection(connection: Connection, dialect: SQLDialect, work: suspend (SeedRepositories) -> T): T {
        val dsl = dslOver(DefaultConnectionProvider(connection), dialect, logSql = false)
        return StoreDSLContext.over(dsl) {
            work(SeedRepositories(UserRepositoryImpl(), ProductRepositoryImpl(), PurchaseRepositoryImpl(), dsl))
        }
    }

    /** The repositories [overConnection] hands its work, and the context they write with. */
    class SeedRepositories internal constructor(
        val users: UserRepository,
        val products: ProductRepository,
        val purchases: PurchaseRepository,
        val dsl: DSLContext,
    )

    /**
     * The module's `DSLContext` over [provider]. Every statement goes through the data guard: values no column can
     * hold, and constraint violations as 400.
     */
    private fun dslOver(provider: ConnectionProvider, dialect: SQLDialect, logSql: Boolean): DSLContext {
        var settings = Settings().withExecuteLogging(logSql)
        if (dialect == SQLDialect.POSTGRES) {
            // The generated classes come from H2: schema "PUBLIC" and upper-case names. On PostgreSQL the DDL
            // names are lower-case and the schema is resolved by the search_path.
            settings = settings.withRenderSchema(false).withRenderNameCase(RenderNameCase.LOWER)
        }
        return DSL.using(DefaultConfiguration().set(provider).set(dialect).set(settings).set(DataGuard()))
    }

    /**
     * The settings of the framework's sign-in for the Store: its users in `EN_USER`, the tables with the default names,
     * the database of the current scope, and the eviction of what expired on [scheduler]. The rest is the framework's
     * default until a `withX` changes it.
     */
    fun authSettings(jwtSecret: String, scheduler: ScheduledExecutor): AuthSettings =
        AuthSettings(StoreAuthUsers(), jwtSecret, STORE_DSL, scheduler)

    /** The database of the current scope, as the framework's sign-in classes take it. */
    val STORE_DSL: () -> DSLContext = { StoreDSLContext.BEAN.get() }

    /**
     * Turns authentication on: registers the framework's [AuthenticationService] over the Store's users
     * ([StoreAuthUsers]), which the actions resolve their caller with, and which the user repository tells when a
     * user's sessions must end; and the keys that sign the web clients' addresses ([IntentSignKeys]).
     *
     * The backend instances tell each other of the sessions that end: by [events] when given (the servers' own
     * mesh); otherwise, on PostgreSQL, through the database ([PostgresSessionEvents], listening until [cleanUp]); on
     * H2 nothing is told.
     *
     * @param scheduler runs the eviction of the expired sessions and challenges
     * @param cleanUp receives the action that removes the authentication service, and stops its eviction
     */
    fun initializeSecurity(
        jwtSecret: String,
        scheduler: ScheduledExecutor,
        refreshTokenTtlDays: Int = 7,
        cleanUp: Defer,
        events: SessionEvents? = null,
    ) {
        val sessionEvents = events ?: sessionEvents(cleanUp)
        val service = AuthenticationServiceImpl(
            authSettings(jwtSecret, scheduler)
                .withRefreshTokenTtl(Duration.ofDays(refreshTokenTtlDays.toLong()))
                .withEvents(sessionEvents)
                .withMeters(StoreSecurityMeters),
        )
        AuthenticationService.BEAN.set(service)
        IntentSignKeys.BEAN.set(IntentSecretStore())
        cleanUp.push {
            IntentSignKeys.BEAN.set(null)
            AuthenticationService.BEAN.set(null)
            service.close()
        }
    }

    private fun sessionEvents(cleanUp: Defer): SessionEvents {
        val source = dataSource
        if (dialect != SQLDialect.POSTGRES || source == null) return SessionEvents.LOCAL
        val events = PostgresSessionEvents(source).start()
        cleanUp.push { events.close() }
        return events
    }
}
