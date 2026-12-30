package br.com.wdc.store.api.rest

import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.action.ApiTasks
import br.com.wdc.framework.rest.action.actions
import br.com.wdc.framework.rest.security.BearerAuthenticator
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.store.api.product.ProductImageUpdate
import br.com.wdc.store.api.rest.doc.StoreApiDocs
import br.com.wdc.store.domain.StoreTransactions
import io.javalin.config.JavalinConfig

/**
 * The Store's HTTP API, built on `framework-rest`: the actions ([StoreApi]), each at its own route under `/api`
 * (`GET /api/products/{productId}`, `POST /api/purchases`, …), and the products' images ([ProductImageRoute]).
 *
 * An action runs for the user the token (`Authorization: Bearer`) names, resolved by the [AuthenticationService];
 * one that is not public is refused (401, `api.SESSION_EXPIRED`) without one. The routes pass the pipeline without a
 * token — each action decides whether it needs a user: the session's (sign-in, renewal…) do not —, and so do the
 * image and `/openapi.json`. A write runs in one transaction of [StoreTransactions], which the invoker opens, and is
 * carried out once per call, public or not.
 *
 * With [ApiTasks], an action that reports how far it got (the image's change) asked with `Prefer: respond-async` is
 * answered at once with a task, which its client follows under `/api/tasks` (ADR 0146).
 *
 * The repositories are not served: what a client may do with the data is what an action does, for the use it was
 * made for (ADR 0047).
 *
 * The backend serves it at the root and under each deployed context too (`/<context>/api/…`, `/<context>/image/…`,
 * `/<context>/openapi.json`): a page published there reaches them by a relative address, behind a proxy that forwards
 * only its prefix as well.
 */
object StoreApiRoutes {

    /**
     * The largest request body, in bytes; above it, 413. It fits the largest image ([ProductImageUpdate.MAX_IMAGE]) in
     * Base64, which grows it by a third, and the rest of its JSON. A proxy in front takes as much
     * (`client_max_body_size` in the Docker's `nginx.conf`).
     */
    const val MAX_REQUEST_SIZE: Long = ProductImageUpdate.MAX_IMAGE * 4L / 3 + 64 * 1024

    /**
     * Builds the API from what is registered in the holders now: the authentication service is required. With a
     * [context], every route is under `/<context>`. The actions run in [invoker], the server's by default, the one its
     * remote views run in too, so a client address has one count of sign-ins either way. With [tasks], the server's,
     * a client may follow the action that reports how far it got as a task; without, it answers when it is done.
     */
    fun create(
        context: String? = null,
        invoker: ApiInvoker<StoreCaller> = StoreApiImpls.invoker,
        tasks: ApiTasks? = null,
    ): RestApi {
        val authService = AuthenticationService.BEAN.get()
        val root = context?.let { "/$it" } ?: ""
        return RestApi {
            security {
                authenticator = BearerAuthenticator { token -> authService.resolveToken(token)?.let(::StorePrincipal) }
                permitAll("GET $root${ProductImageRoute.PATH}", "GET $root/openapi.json")
            }
            openApi {
                StoreApiDocs.configure(this)
                path = "$root/openapi.json"
                basePath = "$root/api"
            }
            securityHeaders()
            serverTiming()
            maxRequestSize = MAX_REQUEST_SIZE

            // the server's invoker: a client address has one count of sign-ins, over REST or a remote view
            group(root) {
                actions(invoker, StoreApi.ALL, tasks = tasks) { call ->
                    StoreCaller.of((call.principal as? StorePrincipal)?.context)
                }
                ProductImageRoute.register(this)
            }
        }
    }

    /**
     * Registers the API on the Javalin being configured, under `/<context>` when there is one. Used by the backend
     * and the tests.
     */
    fun configure(
        config: JavalinConfig,
        context: String? = null,
        invoker: ApiInvoker<StoreCaller> = StoreApiImpls.invoker,
        tasks: ApiTasks? = null,
    ): RestApi = create(context, invoker, tasks).also { it.install(config) }
}
