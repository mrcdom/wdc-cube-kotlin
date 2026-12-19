package br.com.wdc.store.api.rest

import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.action.actions
import br.com.wdc.framework.rest.security.BearerAuthenticator
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.rest.doc.StoreApiDocs
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.domain.security.AuthenticationService
import io.javalin.config.JavalinConfig

/**
 * The Store's HTTP API, built on `framework-rest`: the actions ([StoreApi]), each at its own route under `/api`
 * (`GET /api/products/{productId}`, `POST /api/purchases`, …), and the products' images ([ProductImageRoute]).
 *
 * An action runs for the user the token (`Authorization: Bearer`) names, resolved by the [AuthenticationService];
 * one that is not public is refused (401, `api.SESSION_EXPIRED`) without one. The routes pass the pipeline without a
 * token — each action decides whether it needs a user: the session's (sign-in, renewal…) do not —, and so do the
 * image and `/openapi.json`. A write runs in one transaction of [StoreTransactions], carried out once per call.
 *
 * The repositories are not served: what a client may do with the data is what an action does, for the use it was
 * made for (ADR 0047).
 */
object StoreApiRoutes {

    /** Builds the API from what is registered in the holders now: the authentication service is required. */
    fun create(): RestApi {
        val authService = AuthenticationService.BEAN.get()
        return RestApi {
            security {
                authenticator = BearerAuthenticator { token -> authService.resolveToken(token)?.let(::StorePrincipal) }
                permitAll("GET ${ProductImageRoute.PATH}", "GET /openapi.json")
            }
            transactions {
                serviceSource = { StoreTransactions.BEAN.getOrNull() }
            }
            openApi { StoreApiDocs.configure(this) }

            // an invoker of its own: the sign-ins are counted per client address for this API
            actions(StoreApiImpls.newInvoker(), StoreApi.ALL) { call ->
                StoreCaller.of((call.principal as? StorePrincipal)?.context)
            }
            ProductImageRoute.register(this)
        }
    }

    /** Registers the API on the Javalin being configured. Used by the backend and the tests. */
    fun configure(config: JavalinConfig): RestApi = create().also { it.install(config) }
}
