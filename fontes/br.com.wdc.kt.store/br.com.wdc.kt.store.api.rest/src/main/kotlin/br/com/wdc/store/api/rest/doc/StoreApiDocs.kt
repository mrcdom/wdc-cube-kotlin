package br.com.wdc.store.api.rest.doc

import br.com.wdc.framework.api.server.OpenApiWriter
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.rest.ProductImageRoute

/**
 * The Store API's OpenAPI description, served at `GET /openapi.json` and committed in `docs/openapi.json`: the
 * actions, each from its contract ([OpenApiWriter]); the image route, which is no action, from its own description
 * ([ProductImageRoute.documented]); and what neither says, here: the intro and the tags.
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
        address (and, for a caller with no user id, body), so a call your HTTP client sends again gets the
        first one's answer and is not made twice; one that arrives while the first still runs waits for it, up
        to 30 seconds, and past that is 409 `api.IN_PROGRESS`. Make both ids at random: a counter is someone
        else's id too. The sign-in, the resume and the renewal keep no answer, since theirs are tokens: a copy
        runs again.

        **Timing.** Every answer under `/api` says how long the server took in `Server-Timing`: an action's
        answer as `action;dur=12.345, total;dur=13.456` (the action, then the whole answer, in milliseconds),
        and a failure as `total;dur=…` only.

        **Tasks.** An action that reports how far it got (the change of a product's image) takes
        `Prefer: respond-async`: it is answered at once, `202`, with `Location: /api/tasks/{task}` and
        `{"task", "progress"}`. `GET /api/tasks/{task}` answers `202` with the last report while it runs, then
        the action's own answer, as it would have come without the preference, kept for two minutes;
        `DELETE /api/tasks/{task}` says it is no longer wanted. A task is its caller's: look at it as the same
        user (a renewed token is the same user) with the same `X-Client-Id` as the request that started it, or
        it is `404`. A user holds at most four
        tasks, whatever the client's id, until each answer was read (`429` past it). Without the preference,
        the action answers when it is done.

        **Security.** The server always runs with a JWT secret: every action requires
        `Authorization: Bearer <accessToken>`, except the session's, which give the token
        (`POST /api/auth/challenge`, then `POST /api/auth/login`; `POST /api/auth/refresh` renews it),
        and the product image. An action for some roles only says which in its summary, and refuses
        anyone else with 403 `api.FORBIDDEN`. The tokens are signed with `security.jwt.secret`, or, without
        it, with a key the server makes once and keeps in its work directory: security is always on.
        """.trimIndent()

    /**
     * The document of the API served at [root] (`""`, or `/<context>`): the actions under `<root>/api`, with the route
     * of their tasks when they are followed ([tasks]), and the image at `<root>/image/product/{productId}.png`.
     */
    fun writer(root: String = "", tasks: Boolean = true): OpenApiWriter = OpenApiWriter(StoreApi.ALL).apply {
        title = "WDC Store API"
        version = "1.0.0"
        description = DESCRIPTION
        server = "$root/api"
        this.tasks = tasks
        // the actions are tagged by their subject
        tag(
            "product",
            "The catalog, as the presentation reads it, the products' images, and the change of a price or of an " +
                "image, which only the roles ADMIN and MANAGER may make.",
        )
        tag("purchase", "The caller's purchases: the statement, a receipt, a checkout.")
        tag("session", "Signing in (SCRAM-SHA-256 challenge and proof), resuming, renewing and ending a session; who it is for.")
        tag("task", "Following an action that reports how far it got, asked with `Prefer: respond-async`.")
        customize { document -> document.path(root + ProductImageRoute.PATH, ProductImageRoute.documented()) }
    }
}
