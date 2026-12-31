package br.com.wdc.store.api.rest

import br.com.wdc.framework.api.server.ApiDispatcher
import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.api.server.ApiTasks
import br.com.wdc.framework.api.server.OpenApiWriter
import br.com.wdc.framework.rest.JavalinApiRoutes
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.product.ProductImageUpdate
import br.com.wdc.store.api.rest.doc.StoreApiDocs
import br.com.wdc.store.domain.StoreTransactions
import io.javalin.config.JavalinConfig

/**
 * The Store's HTTP API, on Javalin: the actions ([StoreApi]), each at its own route under `/api`
 * (`GET /api/products/{productId}`, `POST /api/purchases`, …), answered by the framework's [ApiDispatcher] through
 * [JavalinApiRoutes]; the products' images ([ProductImageRoute]) beside them; and the API's document at
 * `/openapi.json` ([StoreApiDocs]).
 *
 * An action runs for the user the token (`Authorization: Bearer`) names, told by the invoker's registry
 * ([StoreApiImpls.AUTHENTICATOR], over the `AuthenticationService`), as for the remote views; one that is not public is
 * refused (401, `api.SESSION_EXPIRED`) without one. Each action decides whether it needs a user: the session's
 * (sign-in, renewal…) do not, nor do the image and `/openapi.json`. A write runs in one transaction of
 * [StoreTransactions], which the invoker opens, and is carried out once per call, public or not.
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
     * The API's OpenAPI document, as it is served under [context] (at the root without one): with the route of the
     * tasks when they are [followed][tasks].
     */
    fun openApi(context: String? = null, tasks: Boolean = true): OpenApiWriter = StoreApiDocs.writer(rootOf(context), tasks)

    /**
     * Registers the API on the Javalin being configured, under `/<context>` when there is one, and sets the server's
     * largest request body ([MAX_REQUEST_SIZE]). The actions run in [invoker], the server's by default, the one its
     * remote views run in too, so a client address has one count of sign-ins either way. With [tasks], the server's, a
     * client may follow the action that reports how far it got as a task; without, it answers when it is done. Used by
     * the backend and the tests.
     */
    fun configure(
        config: JavalinConfig,
        context: String? = null,
        invoker: ApiInvoker = StoreApiImpls.invoker,
        tasks: ApiTasks? = null,
    ) {
        configure(config, context, ApiDispatcher(invoker, StoreApi.ALL, tasks))
    }

    /**
     * Registers the API on the Javalin being configured, under `/<context>` when there is one, answered by
     * [dispatcher], the server's: [configure], with the dispatcher the server keeps.
     */
    fun configure(config: JavalinConfig, context: String?, dispatcher: ApiDispatcher) {
        val root = rootOf(context)
        config.http.maxRequestSize = MAX_REQUEST_SIZE
        JavalinApiRoutes.configure(config, dispatcher, "$root/api")
        ProductImageRoute.configure(config, root)
        JavalinApiRoutes.document(config, "$root/openapi.json", openApi(context, dispatcher.followsTasks).toJson())
    }

    private fun rootOf(context: String?): String = context?.let { "/$it" } ?: ""
}
