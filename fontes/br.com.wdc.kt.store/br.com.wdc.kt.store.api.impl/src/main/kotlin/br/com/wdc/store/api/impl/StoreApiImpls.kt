package br.com.wdc.store.api.impl

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.server.ApiAuthenticator
import br.com.wdc.framework.api.server.ApiLocales
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.auth.api.SessionApiImpls
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.impl.product.ProductApiImpls
import br.com.wdc.store.api.impl.purchase.PurchaseApiImpls
import br.com.wdc.store.api.impl.session.IntentKeyApiImpls
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.i18n.Language
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Clock

/**
 * The implementation of each action of the store's API, registered subject by subject (`XxxApiImpls` in each package
 * of `api.impl`) against its action's contract. A new action goes in [StoreApi.ALL] and in its subject's; the start
 * checks that the server does exactly the actions declared there. This is the only code through which the presenters
 * reach the data: it picks what each answer reads, keeps each read to the caller's rows, and caps what a request may
 * ask for.
 */
object StoreApiImpls {

    /**
     * The registry of the running server, once [start] ran: the web server publishes its actions, and the
     * presentations that run in the same process run them through [actions].
     */
    val REGISTRY = AtomicReference<ApiRegistry?>(null)

    /**
     * Starts the store's actions in this process and keeps the registry in [REGISTRY]; [cleanUp] undoes it. The user
     * of an access token is the [AuthenticationService]'s.
     */
    fun start(cleanUp: Defer): ApiRegistry {
        val registry = registry { token -> AuthenticationService.BEAN.getOrNull()?.resolveToken(token) }
        REGISTRY.set(registry)
        cleanUp.push { REGISTRY.compareAndSet(registry, null) }
        return registry
    }

    /**
     * A registry with every action of the store, started: it does exactly [StoreApi.ALL], for the users
     * [authenticator] tells. A write runs in one transaction of the persistence's [StoreTransactions], the only one it
     * runs in — the REST route opens none —, so an action called over REST and one called inside the server are one
     * and the same. Each registry counts the sign-ins per client address on its own (the framework's
     * [SessionApiImpls]); the server has one, in [REGISTRY].
     */
    fun registry(authenticator: ApiAuthenticator): ApiRegistry {
        val registry = ApiRegistry({ StoreTransactions.BEAN.get() }, authenticator)
        ProductApiImpls.register(registry)
        PurchaseApiImpls.register(registry)
        IntentKeyApiImpls.register(registry)
        SessionApiImpls.register(registry, signInsPerMinute = { StoreConfig.authRequestsPerMinute })
        registry.requireExactly(StoreApi.ALL)
        // an action reads the client's language among the catalog's, and its time zone, or the server's defaults
        registry.invoker().locales = ApiLocales.of(Language.Default.tag, *Language.entries.map { it.tag }.toTypedArray())
        return registry
    }

    /**
     * The actions of a presentation that runs in this process, for the user of [session], asked at each call: each
     * runs its implementation here, with no network between. The server must have started ([start]) by the time the
     * first action runs.
     *
     * @param clientAddress for a presentation whose client is elsewhere (a remote view): what an action counts per
     *   address (the sign-in's limit) counts it, asked at each call; `null`, the default, counts nothing: the
     *   presentation has no client elsewhere
     * @param locale the client's language and time zone, asked at each call: what an action reads in its context
     *   ([br.com.wdc.framework.api.server.ApiContext.language], [br.com.wdc.framework.api.server.ApiContext.zone])
     * @param clock the application's clock, asked at each call: an action's "now" and "today"
     *   ([br.com.wdc.framework.api.server.ApiContext.clock]) are the presentation's, a test's fixed moment included;
     *   `null` for the server's
     */
    fun actions(
        session: () -> ApiSession,
        clientAddress: () -> String? = { null },
        locale: () -> ClientLocale = { ClientLocale.UNKNOWN },
        clock: () -> Clock? = { null },
    ): ActionRunner = object : ActionRunner {
        override suspend fun <O> run(action: ApiAction<O>): O = runner().run(action)

        override suspend fun <O, R> run(action: ApiAction.Reporting<O, R>, progress: ProgressSink<R>): O =
            runner().run(action, progress)

        private fun runner(): LocalActionRunner {
            val registry = checkNotNull(REGISTRY.get()) { "The store's actions have not started" }
            return LocalActionRunner(registry.invoker(), session, false, clientAddress, locale, clock)
        }
    }
}
