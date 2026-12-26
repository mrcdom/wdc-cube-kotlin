package br.com.wdc.store.api.rest.doc

import br.com.wdc.framework.rest.openapi.OpenApiConfig

/**
 * What the Store API's OpenAPI description, served at `GET /openapi.json`, does not take from its routes: the intro,
 * the tags and the security. Each action describes itself (its contract); the image route, itself.
 */
object StoreApiDocs {

    private val DESCRIPTION = """
        The WDC Store's actions: each a use case, at a route of its own under `/api`
        (`GET /api/products/{productId}`, `POST /api/purchases`, …), for the user the token names. Every client of the Store calls them —
        the apps over HTTP, the presentations inside the server — and nothing else reaches the data.

        **Errors.** Every failure answers its status with `{"code", "message", "params"}`
        (`ApiErrorBody`); `code` is `subject.NAME` (`purchase.INVALID_ITEM`), or one of the common ones
        (`api.INVALID_INPUT`, `api.SESSION_EXPIRED`, `api.FORBIDDEN`, `api.IN_PROGRESS`,
        `api.TOO_MANY_REQUESTS`, `api.UNAVAILABLE`, `api.INTERNAL`, …), a path with no action included
        (`api.NOT_FOUND`, `api.METHOD_NOT_ALLOWED`). Each operation lists exactly the ones it may answer.

        **Writes.** Send `X-Request-Id` on each write, a new id per call (the same when you send the call
        again), and `X-Client-Id`, the same for every call of one client, at most 64 characters: a write, public or not, is carried out once per caller, id, method and
        address (and, without a token, body), so a call your HTTP client sends again gets the first one's
        answer and is not made twice; one that arrives while the first still runs is 409 `api.IN_PROGRESS`. Make both ids at random: a counter is someone else's id too. The
        sign-in, the resume and the renewal keep no answer, since theirs are tokens: a copy runs again.

        **Security.** The server always runs with a JWT secret: every action requires
        `Authorization: Bearer <accessToken>`, except the session's, which give the token
        (`POST /api/auth/challenge`, then `POST /api/auth/login`; `POST /api/auth/refresh` renews it),
        and the product image. An action for some roles only says which in its summary, and refuses
        anyone else with 403 `api.FORBIDDEN`. The tokens are signed with `security.jwt.secret`, or, without
        it, with a key the server makes once and keeps in its work directory: security is always on.
        """.trimIndent()

    fun configure(config: OpenApiConfig) {
        config.title = "WDC Store API"
        config.version = "1.0.0"
        config.description = DESCRIPTION
        // the actions are tagged by their subject
        config.tag(
            "product",
            "The catalog, as the presentation reads it, the products' images, and the change of a price or of an " +
                "image, which only the roles ADMIN and MANAGER may make.",
        )
        config.tag("purchase", "The caller's purchases: the statement, a receipt, a checkout.")
        config.tag("session", "Signing in (SCRAM-SHA-256 challenge and proof), resuming, renewing and ending a session; who it is for.")
        // the actions answer under /api; each one that is not public says it carries the token
        config.basePath = "/api"
    }
}
