package br.com.wdc.store.api.rest.doc

import br.com.wdc.framework.api.server.OpenApiDocument
import br.com.wdc.framework.api.server.OpenApiWriter
import br.com.wdc.store.api.StoreApi

/**
 * The Store API's OpenAPI description, served at `GET /openapi.json` and committed in `docs/openapi.json`: the
 * actions, each from its contract ([OpenApiWriter]); the image route, which is no action (the backend's
 * `ImageController`, at [IMAGE_PATH]), from its own description ([imageRoute]); and what neither says, here: the
 * intro, the license and the tags.
 */
object StoreApiDocs {

    /** The products' image route, which is no action: the backend serves it there, and under each context. */
    const val IMAGE_PATH = "/image/product/{productId}.png"

    private val DESCRIPTION = """
        The WDC Store's actions: each a use case, at a route of its own under `/api`
        (`GET /api/products/{productId}`, `POST /api/purchases`, …), for the user the token names. Every client of
        the Store calls them — the apps over HTTP, the presentations inside the server — and nothing else reaches the data.

        **Errors.** Every failure answers its status with `{"code", "message", "params"}`
        (`ApiErrorBody`); `code` is `subject.NAME` (`purchase.INVALID_ITEM`), or one of the common ones
        (`api.INVALID_INPUT`, `api.SESSION_EXPIRED`, `api.FORBIDDEN`, `api.IN_PROGRESS`,
        `api.TOO_MANY_REQUESTS`, `api.UNAVAILABLE`, `api.INTERNAL`, …), a path with no action included
        (`api.NOT_FOUND`, `api.METHOD_NOT_ALLOWED`). Each operation lists exactly the ones it may answer.

        **Writes.** Send `X-Request-Id` on each write, a new id per call (the same when you send the call
        again), and `X-Client-Id`, the same for every call of one client, at most 64 characters: a write,
        public or not, is carried out once per caller, id, method and address (and, without a token,
        body), so a call your HTTP client sends again gets the first one's answer and is not made twice;
        one that arrives while the first still runs is 409 `api.IN_PROGRESS`. Make both ids at random: a
        counter is someone else's id too. The sign-in, the resume and the renewal keep no answer, since
        theirs are tokens: a copy runs again.

        **Language and time zone.** Send `Accept-Language` and `X-Time-Zone` (an IANA zone, such as
        `America/Sao_Paulo`, or an offset, `-03:00`): an answer that holds a text or a day is in the
        first of your languages the Store speaks (`en-US`, `pt-BR`), else the first of the same base
        language, else `en-US`, and in your zone, else the server's. They decide only what you are
        shown, never what you may do.

        **Timing.** Every answer under `/api` says how long the server took in `Server-Timing`: an action's
        answer as `action;dur=12.345, total;dur=13.456` (the action, then the whole answer, in milliseconds), and
        any other, a failure or a task's, as `total;dur=…` only.

        **Tasks.** An action that reports how far it got (the change of a product's image) takes
        `Prefer: respond-async`: it is answered at once, `202`, with `Location: /api/tasks/{task}`,
        `Preference-Applied: respond-async` and `{"task", "progress"}`. `GET /api/tasks/{task}` answers `202`
        with the last report while it runs, then the action's own answer, as it would have come without the
        preference, kept for two minutes; `DELETE /api/tasks/{task}` says it is no longer wanted. A task is its
        caller's: the same user (a renewed token is the same user) with the same `X-Client-Id` as the request
        that started it, or it is `404`. A user holds at most four tasks, running or with an answer not read,
        whatever the client's id (`429` past it). Without the preference, the action answers when it is done.

        **Security.** The server always runs with a JWT secret: every action requires
        `Authorization: Bearer <accessToken>`, except the session's, which give the token
        (`POST /api/auth/challenge`, then `POST /api/auth/login`; `POST /api/auth/refresh` renews it),
        and the product image. An action for some roles only says which in its summary, and refuses
        anyone else with 403 `api.FORBIDDEN`. The tokens are signed with `security.jwt.secret`, or, without
        it, with a key the server makes once and keeps in its work directory: security is always on.
        """.trimIndent().oneLinePerParagraph() + "\n"

    /**
     * The text with each paragraph on one line: the lines of one are joined by a space, the blank line between stays.
     * The description ends with a line break, as a text block does.
     */
    private fun String.oneLinePerParagraph(): String = replace(Regex("(?<=\\S)\n(?=\\S)"), " ")

    /**
     * The document of the API served at [root] (`""`, or `/<context>`): the actions under `<root>/api`, with the route
     * of the tasks of those that report how far they got, and the image at `<root>/image/product/{productId}.png`.
     */
    fun writer(root: String = ""): OpenApiWriter = OpenApiWriter(StoreApi.ALL).apply {
        title = "WDC Store API"
        version = "1.0.0"
        license("MIT", "https://opensource.org/license/mit")
        description = DESCRIPTION
        server = "$root/api"
        // the actions are tagged by their subject
        tag(
            "product",
            "The catalog, as the presentation reads it, the products' images, and the change of a price, " +
                "which only the roles ADMIN and MANAGER may make.",
        )
        tag("purchase", "The caller's purchases: the statement, a receipt, a checkout.")
        tag("session", "Signing in (SCRAM-SHA-256 challenge and proof), resuming, renewing and ending a session; who it is for.")
        customize { document -> document.path(IMAGE_PATH, imageRoute(root.ifEmpty { "/" })) }
    }

    /** The products' image route ([IMAGE_PATH]), which is no action, with its own server: it is not under `/api`. */
    private fun imageRoute(root: String): Map<String, Any?> = linkedMapOf(
        "get" to linkedMapOf(
            "tags" to listOf("product"),
            "summary" to "A product's image",
            "description" to "The image as PNG, scaled to `size` pixels on its longer side when asked (16 to 1024; a " +
                "number outside is brought into it). Revalidated by `ETag`: `If-None-Match` with the current one " +
                "answers 304. Public: an `<img>` points at it.",
            "operationId" to "productImage",
            "parameters" to listOf(
                parameter("productId", "path", "The product", mapOf("type" to "integer", "format" to "int64")),
                parameter(
                    "size", "query", "Pixels on the longer side, 16 to 1024; the original without it",
                    mapOf("type" to "integer", "format" to "int32"),
                ),
                parameter("If-None-Match", "header", "The `ETag` of the image already held", mapOf("type" to "string")),
            ),
            "responses" to linkedMapOf(
                "200" to linkedMapOf(
                    "description" to "The image",
                    "content" to mapOf("image/png" to mapOf("schema" to mapOf("type" to "string", "format" to "binary"))),
                ),
                "204" to mapOf("description" to "The product has no image"),
                "304" to mapOf("description" to "The image held is the current one"),
                "400" to OpenApiDocument.failure(
                    "`api.INVALID_INPUT`: the address names no product number, or `size` is no number",
                ),
                "404" to OpenApiDocument.failure("`api.NOT_FOUND`: no such product"),
                "500" to OpenApiDocument.failure("`api.INTERNAL`: anything else went wrong"),
                "503" to OpenApiDocument.failure("`api.UNAVAILABLE`: the database is out of reach"),
            ),
            // public: no authentication
            "security" to emptyList<Any?>(),
        ),
        "servers" to listOf(mapOf("url" to root)),
    )

    /** A parameter as the document writes it; `required` only on the path's, false being the default. */
    private fun parameter(name: String, location: String, description: String, schema: Map<String, Any?>) =
        linkedMapOf<String, Any?>("name" to name, "in" to location, "description" to description).apply {
            if (location == "path") put("required", true)
            put("schema", schema)
        }
}
