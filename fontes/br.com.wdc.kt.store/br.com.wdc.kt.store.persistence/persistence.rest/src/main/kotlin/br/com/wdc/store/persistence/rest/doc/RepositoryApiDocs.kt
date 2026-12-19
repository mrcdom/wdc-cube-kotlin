package br.com.wdc.store.persistence.rest.doc

import br.com.wdc.framework.domain.criteria.ComparableCriterion
import br.com.wdc.framework.domain.criteria.Criteria
import br.com.wdc.framework.domain.criteria.Criterion
import br.com.wdc.framework.domain.criteria.Operator
import br.com.wdc.framework.domain.criteria.TextCriterion
import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.framework.rest.openapi.OpenApiConfig
import br.com.wdc.framework.rest.openapi.OperationDoc
import br.com.wdc.framework.rest.rpc.RepositoryRpc

/**
 * The content of the repository API's OpenAPI description, served at `GET /openapi.json`.
 *
 * The document is built by `framework-rest` from the registered routes — a served route is never left out.
 * From here come the hand-written operations (applied over the generated ones), the schemas and the intro text.
 *
 * What can be read from the domain is not written here: the fields of each `XxxCriteria` come from
 * `Criteria.criterions()`, the orderings from the entity's `OrderBy` and the operators from [Operator]. So the
 * documentation does not age apart from the code — and `OpenApiSpecTest` checks that it stays so.
 */
object RepositoryApiDocs {

    private val DESCRIPTION = """
        REST access to the Store repositories. Every entity has the same operations, and the client
        and the server read and write with the same codecs. The Store's own clients do not use it:
        they call the actions (`/api/products…`, `/api/purchases…`, tags product and purchase), each a
        use case for the user the token names.

        **Criteria.** Each filterable field is sent as a `Criterion`: an object carrying one or more
        comparison requests. Requests on the same field combine with `AND`, or with `OR` when the field
        sets `"or": true`; different fields always combine with `AND`. A bare value is shorthand for
        equality: `{"name": "Ball"}`.

        **Projection.** `projection` names the fields to bring: a present field is requested, an absent
        one is not. Without it, each entity has a default shape — a purchase is its receipt (date,
        buyer's name, items with their products), an item its quantity, price and product, a product
        its name, price and description, a user its login, name and roles —, cut to what the caller's
        roles read. A to-many field may be a `ProjectedCollection`, which filters, orders and slices
        the collection.

        **Rows.** A query returns at most 1000 rows. A `limit` or `pageSize` above that is refused
        with 400, and so is a `fetch` without `limit` that would bring more — it is not cut short:
        page it with `limit` and `offset`, or with `fetch-page`. A collection a projection asks for has
        its `limit` above 1000 refused. The items of a purchase are asked as a slice: without a `limit`
        (at most 1000) they are refused with 400; page them with `offset`. An item's purchase does not bring its items
        (item → purchase → items): that is refused with 400; ask the purchase for them.

        **Keys.** The server assigns the key of every new row. A new row — and each row of its
        collections — is sent without `id`: one that brings a key is refused with 400.

        **Transactions.** Every write is atomic. To make several writes atomic, open a remote
        transaction under an id of your own (`POST /api/tx/begin`), send it as `X-Tx-Id` on the calls
        — reads too, to see what it already wrote —, one call at a time, and finish with `commit` or
        `rollback`. A user has one such transaction at a time: its other begins wait their turn a
        moment, then get 429. Send `X-Request-Id`, a new id per call: a write is carried out once per
        caller, id, method and address (the path as sent, with its query string), so a call your HTTP
        client sends again gets the first one's answer and is not made twice.

        **Security.** The server always runs with a JWT secret: `/api/repo`, `/api/tx` and
        the actions require `Authorization: Bearer <accessToken>` (the product image is public to
        read) and `/api/auth` gives the token. Without `security.jwt.secret` it does not start, unless
        its configuration says `security.insecure = true` (a local run): then it makes a secret of its
        own at startup, and a restart signs everyone out. What each role may do with each entity — the rows it reaches, the fields it
        reads (as they are or masked), the fields it writes — is the entity's data policy. Projecting,
        filtering or sorting by a field the caller's roles do not read is refused with 403, naming the
        field; the alternative groups of a criteria (`anyOf`) are server-side only, and refused with
        400.
        """.trimIndent()

    private class Entity(
        val name: String,
        val route: String,
        val label: String,
        val criteria: Criteria,
        val orderings: List<Enum<*>>,
        val properties: Map<String, Any>,
        val scope: String,
        /** What a client needs to know of a criteria field, beyond its family. */
        val criteriaNotes: Map<String, String> = emptyMap(),
    )

    /** The hand-written operations, by path and verb. */
    private val operations: Map<String, Any> by lazy {
        val paths = LinkedHashMap<String, Any>()
        entities().forEach { paths.putAll(entityPaths(it)) }
        paths.putAll(imagePaths())
        paths.putAll(transactionPaths())
        paths.putAll(authPaths())
        paths
    }

    private fun operation(path: String, method: String): (OperationDoc.() -> Unit)? {
        @Suppress("UNCHECKED_CAST")
        val op = (operations[path] as Map<String, Any>?)?.get(method) as Map<String, Any?>? ?: return null
        return { raw(op) }
    }

    /** The documentation of one RPC operation of [route]. */
    fun rpcDoc(route: String, op: RepositoryRpc.Operation): (OperationDoc.() -> Unit)? =
        operation("/api/repo/$route/${op.route}", if (op == RepositoryRpc.Operation.GET_BY_ID) "get" else "post")

    fun imageDoc(method: String) = operation("/api/repo/product/{id}/image", method)

    fun transactionDoc(name: String) = operation("/api/tx/$name", if (name == "status") "get" else "post")

    fun authDoc(name: String) = operation("/api/auth/$name", "post")

    /** What does not come from the routes: intro, tags, schemas and reusable parameters. */
    fun configure(config: OpenApiConfig) {
        val entities = entities()
        config.title = "WDC Store — Repository API"
        config.version = "1.0.0"
        config.description = DESCRIPTION
        entities.forEach { config.tag(it.name, it.scope) }
        // the actions are tagged by their subject
        config.tag("product", "The catalog, as the presentation reads it: actions for the user the token names.")
        config.tag("purchase", "The caller's purchases: the statement, a receipt, a checkout.")
        config.tag("Transaction", "Client-driven remote transactions.")
        config.tag("Auth", "Challenge–response login.")
        config.schemas.putAll(schemas(entities))
        config.parameters.putAll(parameters())
        // every call but a public one (the login's) carries the token: the server always runs with security
        config.raw["security"] = listOf(mapOf("bearerAuth" to emptyList<String>()))
    }

    // :: Documento

    private fun entities(): List<Entity> = listOf(
        Entity(
            "Product", "product", "product", ProductCriteria(), ProductCriteria.OrderBy.entries,
            mapOf(
                "id" to key(),
                "name" to string("Product name."),
                "price" to number("Current price."),
                "description" to string(
                    "Long description, in HTML. Only the basic markup is kept (paragraphs, lists, emphasis, links): the " +
                        "server drops the rest — scripts, event handlers, images, `javascript:` links — when it is written.",
                ),
                "image" to mapOf(
                    "type" to "string", "format" to "byte",
                    "description" to "The image, in Base64 — only when a projection asks for it (the default leaves it out). " +
                        "Empty is no image. It is also read and written through `/api/repo/product/{id}/image`.",
                ),
            ),
            "Every role reads the catalog; `ADMIN` and `MANAGER` create, update and delete products, image included.",
        ),
        Entity(
            "User", "user", "user", UserCriteria(), UserCriteria.OrderBy.entries,
            mapOf(
                "id" to key(),
                "userName" to string(
                    "Login, at most 100 characters. It is one user's however it is typed: a login that is another user's in " +
                        "another case, or with spaces around, is refused as already taken (400).",
                ),
                "password" to string(
                    "**Write-only.** Accepted on insert and update; never returned — projecting it is refused (403). It " +
                        "comes encrypted with the session's `publicKey` (RSA-OAEP with SHA-256, the JCE's " +
                        "`RSA/ECB/OAEPWithSHA-256AndMGF1Padding`), in Base64. One that does not decrypt, or is blank, is " +
                        "refused (400).",
                ) + mapOf("writeOnly" to true),
                "name" to string("Display name."),
                "roles" to string("Comma-separated roles (`ADMIN`, `MANAGER`, `CUSTOMER`)."),
            ),
            "`ADMIN` reads and writes every user; `CUSTOMER` reads their own; `MANAGER` reads their own, and the others by name with the login masked. " +
                "An update that writes a user's roles, login or password, and the user's deletion, end that user's sessions: " +
                "their tokens are refused from then on, and the remote views signed in as the user are signed out.",
            criteriaNotes = mapOf(
                "userName" to "The login as written: exact, case-sensitive.",
                "loginKey" to "The login as a sign-in compares it — without the white space around it, in lower case. The value is " +
                    "compared as sent: send it already so (`\"admin\"` for a login typed `\" Admin\"`).",
            ),
        ),
        Entity(
            "Purchase", "purchase", "purchase", PurchaseCriteria(), PurchaseCriteria.OrderBy.entries,
            mapOf(
                "id" to key(),
                "buyDate" to string(
                    "Instant of the purchase, ISO-8601 in UTC. The server's: it dates a purchase sent without one, and a " +
                        "`CUSTOMER` that sends one is refused (403). Only `ADMIN` may state it.",
                ) + mapOf("format" to "date-time"),
                "user" to ref("User", "The buyer. On writes it goes by its key only: with other fields it is refused (403)."),
                "items" to mapOf(
                    "description" to "The purchase items. **In a response** it is an array. **In a projection** it is either an " +
                        "array with one element (the shape of each item) or a `ProjectedCollection` envelope, which also " +
                        "filters, orders and slices the items. On insert, the items are written together with the purchase, " +
                        "each without `id` and without `purchaseId`.",
                    "oneOf" to listOf(
                        mapOf("type" to "array", "items" to schemaRef("PurchaseItem")),
                        schemaRef("ProjectedCollection"),
                    ),
                ),
            ),
            "A purchase is a receipt: `CUSTOMER` reads and creates their own (for themselves only: one for another user is refused, 403), " +
                "`MANAGER` reads their own, only `ADMIN` updates and deletes.",
        ),
        Entity(
            "PurchaseItem", "purchase-item", "purchase item", PurchaseItemCriteria(), PurchaseItemCriteria.OrderBy.entries,
            mapOf(
                "id" to key(),
                "amount" to mapOf("type" to "integer", "format" to "int32", "minimum" to 1, "description" to "Quantity."),
                "price" to number(
                    "Price charged for one unit. The server's: the product's price when the item is created. A `CUSTOMER` that sends one is refused (403).",
                ),
                "product" to ref(
                    "Product",
                    "The product, required. On writes it goes by its key only: with other fields it is refused (403). An unknown one is refused (400).",
                ),
                "purchaseId" to long("Key of the purchase the item belongs to. Absent when the item travels inside its purchase."),
                "purchase" to ref(
                    "Purchase",
                    "The purchase the item belongs to, in place of `purchaseId` when a projection asks for fields of it.",
                ),
            ),
            "`CUSTOMER` reads the items of their own purchases, and creates items only inside a new purchase (its `items`): an item sent on its own is refused (403). " +
                "The price is the server's. `MANAGER` reads the items of their own purchases; only `ADMIN` inserts an item on its own, updates and deletes.",
        ),
    )

    private fun schemas(entities: List<Entity>): Map<String, Any> {
        val schemas = LinkedHashMap<String, Any>()
        schemas["Error"] = obj("An error response.", "error" to string("What went wrong."))
        schemas["SuccessResponse"] = obj("Outcome of a write.", "success" to boolean("Whether a row was written."))
        schemas["CountResponse"] = obj("A number of rows.", "count" to mapOf("type" to "integer", "format" to "int32"))
        schemas["CriterionPredicate"] = criterionPredicate()
        schemas["Criterion"] = criterion()
        schemas["ProjectedCollection"] = projectedCollection()
        for (entity in entities) {
            schemas[entity.name] = mapOf(
                "type" to "object",
                "description" to "A ${entity.label}. In a **projection**, a present field means \"bring this field\" — its value is ignored.",
                "properties" to entity.properties,
            )
            schemas["${entity.name}InsertRequest"] = mapOf(
                "description" to "The new ${entity.label}: bare, or in an envelope that also says what to answer with.",
                "oneOf" to listOf(
                    schemaRef(entity.name),
                    obj(
                        "The envelope.",
                        "entity" to ref(entity.name, "The new row, without its key."),
                        "projection" to ref(entity.name, "The fields of the stored row to answer with. Without it, the row's own fields."),
                    ) + mapOf("required" to listOf("entity")),
                ),
            )
            schemas["${entity.name}InsertResponse"] = obj(
                "Outcome of an insert: `{success, id, entity}`, or `{\"success\": false}` alone when nothing was inserted.",
                "success" to boolean("Whether the row was inserted."),
                "id" to long("The key the server assigned. Only when `success` is `true`."),
                "entity" to ref(
                    entity.name,
                    "The row as stored — the key, what the server decided —, cut to what the caller's roles read. Only when `success` is `true`.",
                ),
            ) + mapOf("required" to listOf("success"))
            schemas["${entity.name}Criteria"] = criteriaSchema(entity)
            schemas["${entity.name}FetchRequest"] = fetchRequest(entity, paged = false)
            schemas["${entity.name}FetchPageRequest"] = fetchRequest(entity, paged = true)
            schemas["${entity.name}List"] = obj("The rows found.", "items" to mapOf("type" to "array", "items" to schemaRef(entity.name)))
            schemas["${entity.name}Page"] = obj(
                "One page of rows.",
                "items" to mapOf("type" to "array", "items" to schemaRef(entity.name)),
                "totalItems" to mapOf("type" to "integer", "format" to "int32", "description" to "Rows matching the criteria, across all pages."),
            )
        }
        schemas["TransactionStarted"] = obj("A remote transaction.", "txId" to string("The id the client chose. Send it in `X-Tx-Id`."))
        schemas["TransactionStatus"] = obj(
            "State of a remote transaction.",
            "status" to mapOf("type" to "string", "enum" to listOf("open", "committed", "rolledback", "unknown")),
        )
        schemas["AuthTokens"] = obj(
            "An authenticated session.",
            "userId" to long("The user."),
            "accessToken" to string("JWT for the `Authorization: Bearer` header."),
            "refreshToken" to string("Exchange it for a new session at `/api/auth/refresh`."),
            "expiresAt" to string("When the access token expires.") + mapOf("format" to "date-time"),
            "publicKey" to string("RSA public key (Base64) to encrypt a password sent on a user write."),
            "intentSignKey" to string("Per-user key the web clients use to sign navigation intents."),
            "serverSignature" to string("On login only: the Base64 SCRAM server signature. A client that does not get the one it expects is not talking to the real server."),
            "displayName" to string("On login only: the name the user goes by, for the screens to show."),
        )

        return schemas
    }

    private fun parameters(): Map<String, Any> = mapOf(
        "TxId" to mapOf(
            "name" to "X-Tx-Id", "in" to "header", "required" to false, "schema" to mapOf("type" to "string"),
            "description" to "Joins the call to this remote transaction: a write is then confirmed only by the commit, and a read sees what " +
                "the transaction already wrote. One call at a time: a transaction in use by another request answers 409. " +
                "An unknown, finished or expired one answers 410; someone else's, 403.",
        ),
        "RequestId" to mapOf(
            "name" to "X-Request-Id", "in" to "header", "required" to false, "schema" to mapOf("type" to "string"),
            "description" to "The id of this call, a new one per call; one longer than 64 characters is refused (400). A write that " +
                "succeeded is carried out once per caller, id, method and address (the path as sent, with its query string): the same " +
                "call again, within two minutes, gets the first one's answer; one that arrives while the first is still running waits " +
                "for it, and gets 409 if it has not ended in 30 seconds. The same id on another method or address is another call. " +
                "The caller is the authenticated user and its `X-Client-Id`.",
        ),
        "ClientId" to mapOf(
            "name" to "X-Client-Id", "in" to "header", "required" to false, "schema" to mapOf("type" to "string"),
            "description" to "Identifies the client instance. A remote transaction belongs to the authenticated user **and** this id — " +
                "send the same one on every call of the transaction.",
        ),
    )

    // :: Criterion

    private fun criterionPredicate(): Map<String, Any> = mapOf(
        "type" to "object",
        "description" to "One comparison request.",
        "required" to listOf("o"),
        "properties" to mapOf(
            "o" to mapOf(
                "type" to "string",
                "enum" to Operator.entries.map { it.name },
                "description" to "The operator. An operator the server does not know is ignored.",
            ),
            "v" to mapOf(
                "type" to "array",
                "items" to emptyMap<String, Any>(),
                "description" to "The operands: one for a comparison, two for `BETWEEN`, any number for `IN`, none for `IS_NULL` and `IS_NOT_NULL`.",
            ),
        ),
    )

    private fun criterion(): Map<String, Any> = mapOf(
        "description" to "The filter on one field: an object with the comparison requests, or a bare value meaning equality. " +
            "Requests accumulate: `{\"p\":[{\"o\":\"GE\",\"v\":[10.5]},{\"o\":\"LE\",\"v\":[20.5]}]}` is a range.",
        "oneOf" to listOf(
            mapOf(
                "type" to "object",
                "properties" to mapOf(
                    "or" to mapOf("type" to "boolean", "description" to "`true` combines the requests of this field with `OR` (default `AND`)."),
                    "p" to mapOf("type" to "array", "items" to schemaRef("CriterionPredicate"), "description" to "The comparison requests."),
                ),
            ),
            mapOf("type" to "string"), mapOf("type" to "number"), mapOf("type" to "boolean"),
        ),
        // the properties also sit at the top level, for readers that don't resolve the oneOf
        "properties" to mapOf(
            "or" to mapOf("type" to "boolean"),
            "p" to mapOf("type" to "array", "items" to schemaRef("CriterionPredicate")),
        ),
    )

    /** The fields come from `criterions()` and the orderings from the entity's `OrderBy`. */
    private fun criteriaSchema(entity: Entity): Map<String, Any> {
        val properties = LinkedHashMap<String, Any>()
        for (criterion in entity.criteria.criterions()) {
            properties[criterion.name] = mapOf(
                "allOf" to listOf(schemaRef("Criterion")),
                "description" to family(criterion) + (entity.criteriaNotes[criterion.name]?.let { " $it" } ?: ""),
            )
        }
        properties["orderBy"] = mapOf(
            "type" to "string",
            "enum" to entity.orderings.map { it.name },
            "description" to "Named ordering. An unknown value is refused with 400.",
        )
        return mapOf(
            "type" to "object",
            "description" to "Filter fields of ${entity.label}. Fields combine with `AND`; an absent field does not filter.",
            "properties" to properties,
        )
    }

    /** The criterion's family, read from its class — the same distinction the compiler imposes on whoever builds the filter. */
    private fun family(criterion: Criterion<*, *>): String = when (criterion) {
        is TextCriterion<*> -> "Text field: equality, comparison, `LIKE`/`ILIKE` (wildcards are part of the value), `IN`, null tests."
        is ComparableCriterion<*, *> -> "Ordered field: equality, `GT`/`GE`/`LT`/`LE`, `BETWEEN`, `IN`, null tests."
        else -> "Identity field: equality, `NE`, `IN`, null tests."
    }

    private fun projectedCollection(): Map<String, Any> = mapOf(
        "type" to "object",
        "description" to "A to-many field in a projection, with what to bring from the collection.",
        "required" to listOf("shape"),
        "properties" to mapOf(
            "shape" to mapOf("type" to "object", "description" to "The projection of each element."),
            "where" to mapOf("type" to "object", "description" to "Criteria of the element type, `orderBy` included."),
            "limit" to mapOf(
                "type" to "integer", "format" to "int32", "minimum" to 0, "maximum" to RowCap.MAX_ROWS,
                "description" to "At most this many elements, for each row that has the collection. Without it, a collection of more " +
                    "than ${RowCap.MAX_ROWS} elements is refused (400).",
            ),
            "offset" to mapOf("type" to "integer", "format" to "int32", "minimum" to 0, "description" to "Skip this many elements."),
        ),
    )

    private fun fetchRequest(entity: Entity, paged: Boolean): Map<String, Any> {
        val slice: Map<String, Any> = if (paged) {
            mapOf(
                "page" to mapOf("type" to "integer", "format" to "int32", "minimum" to 0, "description" to "Zero-based page."),
                "pageSize" to mapOf(
                    "type" to "integer", "format" to "int32", "minimum" to 1, "maximum" to RowCap.MAX_ROWS,
                    "description" to "Rows per page. Required: without it, or outside 1 to ${RowCap.MAX_ROWS}, the request is refused (400).",
                ),
            )
        } else {
            mapOf(
                "offset" to mapOf("type" to "integer", "format" to "int32", "minimum" to 0, "description" to "Rows to skip; `0` skips none."),
                "limit" to mapOf(
                    "type" to "integer", "format" to "int32", "minimum" to 0, "maximum" to RowCap.MAX_ROWS,
                    "description" to "Maximum rows; `0`, or absent, means no limit — and then a query that would bring more than " +
                        "${RowCap.MAX_ROWS} rows is refused (400), not cut short.",
                ),
            )
        }
        return mapOf(
            "description" to "The criteria fields of ${entity.label}, plus what to bring and which rows.",
            "allOf" to listOf(
                schemaRef("${entity.name}Criteria"),
                mapOf("type" to "object", "properties" to (mapOf("projection" to schemaRef(entity.name)) + slice)) +
                    (if (paged) mapOf("required" to listOf("pageSize")) else emptyMap()),
            ),
        )
    }

    // :: Rotas

    private fun entityPaths(e: Entity): Map<String, Any> {
        val base = "/api/repo/${e.route}"
        val tag = listOf(e.name)
        return linkedMapOf(
            "$base/insert" to post(
                tag, "Insert a ${e.label}",
                "Transactional. The server assigns the key: a row sent with `id` is refused with 400. The answer carries the row as stored.",
                "${e.name}InsertRequest", "${e.name}InsertResponse", write = true,
            ),
            "$base/update" to post(
                tag, "Update a ${e.label}",
                "Transactional. Partial: **the keys present in the body** are the fields to update — including to `null`. The id is required. " +
                    "A caller whose roles do not update the entity is refused with 403, before anything is read. " +
                    "`success` is `false` when no row has that key.",
                e.name, "SuccessResponse", write = true,
                more = mapOf(
                    "404" to error(
                        "The row does not exist, or is out of the caller's reach — told the same way — for a caller whose roles update " +
                            "only some rows. No role is granted so today: whoever updates an entity updates every row of it.",
                    ),
                ),
            ),
            "$base/delete" to post(
                tag, "Delete by criteria",
                "Transactional. At least one criteria field is required: an empty criteria is refused with 400. " +
                    "A caller whose roles do not delete the entity is refused with 403.",
                "${e.name}Criteria", "CountResponse", write = true,
            ),
            "$base/count" to post(tag, "Count by criteria", "The rows the caller reaches.", "${e.name}Criteria", "CountResponse"),
            "$base/fetch" to post(
                tag, "Fetch by criteria", "At most ${RowCap.MAX_ROWS} rows: see `limit`. Without `orderBy`, the rows come in key order.",
                "${e.name}FetchRequest", "${e.name}List",
            ),
            "$base/fetch-page" to post(
                tag, "Fetch one page", "`pageSize` is required, 1 to ${RowCap.MAX_ROWS}. Without `orderBy`, the rows come in key order.",
                "${e.name}FetchPageRequest", "${e.name}Page",
            ),
            "$base/fetch-by-id" to mapOf(
                "post" to operation(tag, "Fetch by key, with a projection", "") + mapOf(
                    "parameters" to listOf(paramRef("TxId"), paramRef("ClientId")),
                    "requestBody" to body(
                        mapOf(
                            "type" to "object", "required" to listOf("id"),
                            "properties" to mapOf("id" to long("The key."), "projection" to schemaRef(e.name)),
                        )
                    ),
                    "responses" to responses(e.name) + refusals(write = false) + notFound(),
                ),
            ),
            "$base/{id}" to mapOf(
                "get" to operation(tag, "Fetch by key, with the default projection", "") + mapOf(
                    "parameters" to listOf(idParameter(), paramRef("TxId"), paramRef("ClientId")),
                    "responses" to responses(e.name) + refusals(write = false) + notFound(),
                ),
            ),
        )
    }

    private fun imagePaths(): Map<String, Any> = mapOf(
        "/api/repo/product/{id}/image" to mapOf(
            "get" to operation(
                listOf("Product"), "Read the product image",
                "Public: no authentication required. The answer carries an `ETag` and `Cache-Control: no-cache`: a client keeps the " +
                    "image and asks again with `If-None-Match`, and gets 304 while the image is the same.",
            ) + mapOf(
                "security" to listOf(emptyMap<String, Any>()),
                "parameters" to listOf(
                    idParameter(),
                    mapOf(
                        "name" to "size", "in" to "query", "required" to false,
                        "schema" to mapOf("type" to "integer", "minimum" to 16, "maximum" to 1024),
                        "description" to "Largest side, in pixels. The image is scaled down, never up. A value outside 16 to 1024 is " +
                            "brought to the nearest of the two; one that is not an integer is ignored.",
                    ),
                    mapOf(
                        "name" to "If-None-Match", "in" to "header", "required" to false, "schema" to mapOf("type" to "string"),
                        "description" to "The `ETag` of the image the client already has.",
                    ),
                ),
                "responses" to mapOf(
                    "200" to mapOf(
                        "description" to "The image.",
                        "headers" to etagHeader(),
                        "content" to mapOf("image/png" to mapOf("schema" to mapOf("type" to "string", "format" to "binary"))),
                    ),
                    "204" to mapOf("description" to "The product has no image."),
                    "304" to mapOf("description" to "The image is the one `If-None-Match` names.", "headers" to etagHeader()),
                    "400" to error("The id is not a number."),
                    "404" to error("No such product."),
                ),
            ),
            "put" to operation(
                listOf("Product"), "Replace the product image",
                "Transactional. Checked as an update of the product's `image` field. An empty body leaves the product without an image. " +
                    "`success` is `false` when no product has that key. Carried out once per call, like every write (`X-Request-Id`).",
            ) + mapOf(
                "parameters" to listOf(idParameter(), paramRef("TxId"), paramRef("ClientId"), paramRef("RequestId")),
                "requestBody" to mapOf(
                    "required" to true,
                    "content" to mapOf("application/octet-stream" to mapOf("schema" to mapOf("type" to "string", "format" to "binary"))),
                ),
                "responses" to responses("SuccessResponse") + refusals(write = true),
            ),
        ),
    )

    private fun etagHeader(): Map<String, Any> =
        mapOf("ETag" to mapOf("schema" to mapOf("type" to "string"), "description" to "Identifies this image, at this size."))

    private fun transactionPaths(): Map<String, Any> {
        val tag = listOf("Transaction")
        fun outcome(summary: String, description: String, conflicts: String, gone: String) = mapOf(
            "post" to operation(tag, summary, description) + mapOf(
                "parameters" to listOf(paramRef("TxId"), paramRef("ClientId")),
                "responses" to responses("TransactionStatus") + mapOf(
                    "400" to error("`X-Tx-Id` is missing."),
                    "403" to error("The transaction belongs to someone else."),
                    "409" to error(conflicts),
                    "410" to error(gone),
                ),
            ),
        )
        return linkedMapOf(
            "/api/tx/begin" to mapOf(
                "post" to operation(
                    tag, "Open a remote transaction",
                    "The client names the transaction (`txId`), so that a begin whose answer is lost can be rolled back by " +
                        "that id; the same begin again answers the transaction already open. The owner is the authenticated " +
                        "user and its `X-Client-Id`. While it is open, a write of the " +
                        "same owner **without** `X-Tx-Id` is refused with 409. A user has one transaction of its own at a " +
                        "time, whatever `X-Client-Id` it sends: another begin waits its turn for a few seconds, then gets 429. " +
                        "A transaction idle for a few seconds, or open for too long, is rolled back by the server: a call " +
                        "that carries its id is then answered 410, and its commit 409.",
                ) + mapOf(
                    "parameters" to listOf(paramRef("ClientId")),
                    "requestBody" to body(
                        obj(
                            "The transaction to open.",
                            "txId" to string("The id the client chose: 1 to 64 letters, digits or `-` (a UUID)."),
                            "parentTxId" to string("For a transaction opened beside an open one (`requiresNew`): that one's id. It waits for no turn."),
                        ) + mapOf("required" to listOf("txId")),
                    ),
                    "responses" to responses("TransactionStarted") + mapOf(
                        "400" to error("No `txId`, or one that is not 1 to 64 letters, digits or `-`."),
                        "403" to error("`parentTxId` names someone else's transaction."),
                        "409" to error(
                            "The id is another owner's, or already finished — rolled back by its id before this begin arrived, too; " +
                                "or the parent already has a transaction beside it.",
                        ),
                        "410" to error("`parentTxId` names a transaction that is unknown, finished or expired."),
                        "429" to mapOf(
                            "description" to "No turn within the wait, or too many begins already waiting: try again after `Retry-After` " +
                                "seconds. Or too many transactions open, the user's or the server's: then without `Retry-After`.",
                            "headers" to retryAfterHeader(),
                            "content" to mapOf("application/json" to mapOf("schema" to schemaRef("Error"))),
                        ),
                    ),
                ),
            ),
            "/api/tx/commit" to outcome(
                "Commit",
                "Idempotent: committing again answers the same. When the answer is lost, or is a 409, `GET /api/tx/status` tells what happened.",
                conflicts = "The transaction was rolled back instead: a request inside it failed, so it was doomed. Or it is in use by " +
                    "another request, is being finished by another one (try again), or was already rolled back — by the server too, " +
                    "when it was left idle or open for too long.",
                gone = "Unknown transaction: never begun, or finished too long ago for the server to remember.",
            ),
            "/api/tx/rollback" to outcome(
                "Roll back",
                "Idempotent: rolling back again answers the same. A transaction in use by a request is rolled back all the same. " +
                    "The rollback of an id never begun is recorded as its outcome: it is how a begin whose answer was lost is undone, " +
                    "and that begin, arriving late, is refused (409).",
                conflicts = "The transaction was already committed, or is being finished by another request (try again).",
                gone = "Unknown transaction, when its rollback cannot be recorded: the caller is one the server cannot tell apart " +
                    "(no user and no `X-Client-Id`), or too many such rollbacks are being kept.",
            ),
            "/api/tx/status" to mapOf(
                "get" to operation(
                    tag, "State of a transaction",
                    "Tells what happened when the answer of a commit or rollback was lost. A transaction being finished answers `open` " +
                        "until its outcome is recorded: ask again. `unknown` is an id the server does not have — never begun, or " +
                        "finished too long ago.",
                ) + mapOf(
                    "parameters" to listOf(paramRef("TxId"), paramRef("ClientId")),
                    "responses" to responses("TransactionStatus") + mapOf(
                        "400" to error("`X-Tx-Id` is missing."),
                        "403" to error("The transaction belongs to someone else."),
                    ),
                ),
            ),
        )
    }

    private fun authPaths(): Map<String, Any> {
        val tag = listOf("Auth")
        val open = mapOf("security" to listOf(emptyMap<String, Any>()))
        fun credentials(vararg fields: Pair<String, Any>) =
            body(mapOf("type" to "object", "required" to fields.map { it.first }, "properties" to mapOf(*fields)))
        return linkedMapOf(
            "/api/auth/challenge" to mapOf(
                "post" to operation(
                    tag, "Start a sign-in",
                    "SCRAM-SHA-256 (RFC 5802, RFC 7677): a nonce for the user, and the salt and iteration count of the user's verifier. An unknown user gets made-up parameters, the same every time.",
                ) + open + mapOf(
                    "requestBody" to credentials("userName" to string("Login, as typed: the server compares it without the white space around it, in lower case.")),
                    "responses" to mapOf(
                        "200" to okResponse(
                            mapOf(
                                "type" to "object",
                                "properties" to mapOf(
                                    "nonce" to string("Single use, for this user only."),
                                    "salt" to string("Base64 salt of the user's verifier."),
                                    "iterations" to mapOf("type" to "integer", "description" to "PBKDF2 iterations of the user's verifier."),
                                    "expiresAt" to string("When the nonce stops being accepted.") + mapOf("format" to "date-time"),
                                ),
                            )
                        ),
                        "400" to error("`userName` is missing."),
                        "429" to tooMany("Too many `/api/auth` requests from this address in this minute."),
                    ),
                ),
            ),
            "/api/auth/login" to mapOf(
                "post" to operation(
                    tag, "Log in",
                    "The password never travels: the client sends its SCRAM proof over `n=<userName>,r=<nonce>`, and the answer carries the server's signature, for the client to check.",
                ) + open + mapOf(
                    "requestBody" to credentials(
                        "userName" to string("Login."),
                        "proof" to string("Base64 SCRAM-SHA-256 client proof."),
                        "nonce" to string("The nonce from `/api/auth/challenge`, made for this user."),
                    ),
                    "responses" to responses("AuthTokens") + mapOf(
                        "400" to error("`userName`, `proof` or `nonce` is missing."),
                        "401" to error("Invalid credentials: a wrong password, an unknown user, or a nonce that is not this user's, was used or expired."),
                        "429" to tooMany(
                            "Too many `/api/auth` requests from this address in this minute; or too many failed sign-ins on this user — " +
                                "after five in a row each attempt waits, from 30 seconds up to 15 minutes, whatever the password.",
                        ),
                    ),
                ),
            ),
            "/api/auth/refresh" to mapOf(
                "post" to operation(
                    tag, "Renew the session",
                    "Answers a new access token **and a new refresh token**: the one sent stops being accepted. The new session " +
                        "carries the user's roles and login as they are now.",
                ) + open + mapOf(
                    "requestBody" to credentials("refreshToken" to string("The refresh token of the session.")),
                    "responses" to responses("AuthTokens") + mapOf(
                        "400" to error("`refreshToken` is missing."),
                        "401" to error("Invalid or expired refresh token, or a session that was ended."),
                        "429" to tooMany("Too many `/api/auth` requests from this address in this minute."),
                    ),
                ),
            ),
            "/api/auth/logout" to mapOf(
                "post" to operation(tag, "End the session", "Answers the same whether or not the token named a session.") + open + mapOf(
                    "requestBody" to credentials("refreshToken" to string("The refresh token of the session.")),
                    "responses" to responses("SuccessResponse"),
                ),
            ),
        )
    }

    // :: Pieces

    private fun operation(tags: List<String>, summary: String, description: String): Map<String, Any> =
        linkedMapOf<String, Any>("tags" to tags, "summary" to summary).apply { if (description.isNotEmpty()) put("description", description) }

    private fun post(
        tags: List<String>,
        summary: String,
        description: String,
        request: String,
        response: String,
        write: Boolean = false,
        more: Map<String, Any> = emptyMap(),
    ): Map<String, Any> {
        val op = LinkedHashMap(operation(tags, summary, description))
        op["parameters"] = if (write) {
            listOf(paramRef("TxId"), paramRef("ClientId"), paramRef("RequestId"))
        } else {
            listOf(paramRef("TxId"), paramRef("ClientId"))
        }
        op["requestBody"] = body(schemaRef(request))
        op["responses"] = responses(response) + refusals(write) + more
        return mapOf("post" to op)
    }

    private fun body(schema: Map<String, Any>): Map<String, Any> =
        mapOf("required" to true, "content" to mapOf("application/json" to mapOf("schema" to schema)))

    private fun okResponse(schema: Map<String, Any>): Map<String, Any> =
        mapOf("description" to "OK", "content" to mapOf("application/json" to mapOf("schema" to schema)))

    private fun responses(schema: String): Map<String, Any> = mapOf("200" to okResponse(schemaRef(schema)))

    private fun error(description: String): Map<String, Any> =
        mapOf("description" to description, "content" to mapOf("application/json" to mapOf("schema" to schemaRef("Error"))))

    private fun notFound(): Map<String, Any> = mapOf("404" to error("No row with this key (or it is outside the caller's scope)."))

    /** A 429 that says when to try again. */
    private fun tooMany(description: String): Map<String, Any> = mapOf(
        "description" to "$description Try again after `Retry-After` seconds.",
        "headers" to retryAfterHeader(),
        "content" to mapOf("application/json" to mapOf("schema" to schemaRef("Error"))),
    )

    private fun retryAfterHeader(): Map<String, Any> =
        mapOf("Retry-After" to mapOf("schema" to mapOf("type" to "integer"), "description" to "Seconds to wait before trying again."))

    /**
     * What a repository route refuses.
     *
     * @param once whether the route carries a write out once per `X-Request-Id`
     */
    private fun refusals(write: Boolean, once: Boolean = write): Map<String, Any> {
        val invalid = if (write) {
            "Invalid request: the key of a new row, update without the id, delete with empty criteria, a constraint the data " +
                "refuses (a required field without a value, a reference to a row that does not exist, a value already taken), " +
                "a value a column cannot hold (text too long, a number out of range), an `anyOf` key in a criteria, " +
                "malformed JSON" + (if (once) ", an `X-Request-Id` longer than 64 characters…" else "…")
        } else {
            "Invalid request: unknown `orderBy`, a malformed criterion (operands that do not fit the operator, a value that does " +
                "not read), `limit`, `offset`, `page` or `pageSize` that is not a JSON integer or is negative, `limit` or `pageSize` " +
                "above ${RowCap.MAX_ROWS}, a query without `limit` that would bring more than ${RowCap.MAX_ROWS} rows, a collection's " +
                "`limit` above ${RowCap.MAX_ROWS}, the items of a purchase without a `limit`, an item's purchase asked with its items, an `anyOf` key…"
        }
        val conflict = buildString {
            if (write) append("The caller has a remote transaction open and the write came without `X-Tx-Id`. Or the ")
            else append("The ")
            append("transaction named by `X-Tx-Id` is in use by another request.")
            if (once) append(" Or the call is a copy (same `X-Request-Id`) of a write still being carried out after 30 seconds.")
        }
        return linkedMapOf(
            "400" to error(invalid),
            "401" to error("Missing or invalid token."),
            "403" to error(
                "The caller's roles do not allow the operation, or a field it names (the message lists them). " +
                    "Or `X-Tx-Id` names someone else's transaction.",
            ),
            "409" to error(conflict),
            "410" to error("`X-Tx-Id` names a remote transaction that is unknown, finished or expired."),
        )
    }

    private fun idParameter(): Map<String, Any> =
        mapOf("name" to "id", "in" to "path", "required" to true, "schema" to mapOf("type" to "integer", "format" to "int64"))

    private fun schemaRef(name: String): Map<String, Any> = mapOf("\$ref" to "#/components/schemas/$name")

    private fun paramRef(name: String): Map<String, Any> = mapOf("\$ref" to "#/components/parameters/$name")

    private fun ref(name: String, description: String): Map<String, Any> =
        mapOf("allOf" to listOf(schemaRef(name)), "description" to description)

    private fun obj(description: String, vararg properties: Pair<String, Any>): Map<String, Any> =
        mapOf("type" to "object", "description" to description, "properties" to linkedMapOf(*properties))

    private fun string(description: String): Map<String, Any> = mapOf("type" to "string", "description" to description)

    private fun boolean(description: String): Map<String, Any> = mapOf("type" to "boolean", "description" to description)

    private fun number(description: String): Map<String, Any> = mapOf("type" to "number", "format" to "double", "description" to description)

    private fun long(description: String): Map<String, Any> = mapOf("type" to "integer", "format" to "int64", "description" to description)

    private fun key(): Map<String, Any> =
        long("Primary key, assigned by the server. A new row is sent without it: one that brings a key is refused with 400.")
}
