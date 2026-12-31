package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.framework.api.ParamLocation
import kotlin.reflect.javaType

/**
 * The OpenAPI document of the actions an [ApiDispatcher] answers, made from their contracts: the subject as its tag,
 * the summary and description, the path and query parameters with their bounds, the body, the answer with its
 * `Server-Timing`, the security when it needs a session, and exactly the failures it may answer, grouped by status,
 * each with the body `ApiErrorBody` every failure has — those it declares, and those the dispatcher answers by itself:
 * `api.INVALID_INPUT` when it takes a request, `api.SESSION_EXPIRED` when it is not public, `api.IN_PROGRESS` on a
 * write that keeps its answer, `api.TOO_MANY_REQUESTS` when it may be a task, `api.UNAVAILABLE` and `api.INTERNAL`.
 * The structures an action takes and gives are read from their fields, with their `@ApiDoc`
 * ([br.com.wdc.framework.api.doc.ApiDoc]).
 *
 * With [tasks], the document has the route where the tasks of the actions that report how far they got are followed
 * (`/tasks/{task}`). A route that is not an action (an image, the document itself) goes in by a [customize]r.
 *
 * ```kotlin
 * val json = OpenApiWriter(ShopApi.ALL).apply {
 *     title = "Shop API"
 *     tag("order", "The caller's orders.")
 *     customize { document -> document.path("/logo.png", logoRoute) }
 * }.toJson()
 * ```
 *
 * @param contracts the actions' contracts, as the dispatcher has them
 */
class OpenApiWriter(contracts: Collection<ActionContract<*, *, *>>) {

    private val contracts: List<ActionContract<*, *, *>> = contracts.toList()

    var title: String = "API"
    var version: String = "1.0.0"
    var description: String? = null

    private var license: Map<String, Any?>? = null

    /** The license of the API, by its [name] and the [url] of its text (`MIT`, `https://opensource.org/license/mit`). */
    fun license(name: String, url: String) {
        license = linkedMapOf("name" to name, "url" to url)
    }

    /** Where the actions answer, the document's server: `/api` unless told another (`/<context>/api`). */
    var server: String = HttpActionRunner.DEFAULT_BASE_PATH

    /** Whether the dispatcher follows the tasks ([ApiTasks]): by default, when an action reports how far it got. */
    var tasks: Boolean = this.contracts.any { it.progress != null }

    private val tags = LinkedHashMap<String, String?>()
    private val customizers = ArrayList<(OpenApiDocument) -> Unit>()

    /** The description of the tag [name] (an action's subject); the tags described go first, in this order. */
    fun tag(name: String, description: String) {
        tags[name] = description
    }

    /** A change to the document once the actions are in it: a route that is no action, say. */
    fun customize(customizer: (OpenApiDocument) -> Unit) {
        customizers += customizer
    }

    /** The document, with what each customizer changed. */
    fun document(): OpenApiDocument {
        val schemas = OpenApiSchemas()
        // the routes go in by how few variables they have, as the dispatcher matches them
        val ordered = contracts.sortedBy { it.routeVariables.size }
        val reporting = if (tasks) contracts.filter { it.progress != null } else emptyList()
        val tagNames = LinkedHashMap(tags)
        val paths = LinkedHashMap<String, Any?>()
        if (tasks) {
            paths["${Api.TASKS_ROUTE}/{task}"] = linkedMapOf<String, Any?>(
                "get" to followOperation(reporting, schemas),
                "delete" to stopOperation(reporting),
            )
            tagNames.putIfAbsent(TASKS_TAG, null)
        }
        for (contract in ordered) {
            @Suppress("UNCHECKED_CAST")
            val item = paths.getOrPut(contract.route) { LinkedHashMap<String, Any?>() } as MutableMap<String, Any?>
            item[contract.method.name.lowercase()] = operationOf(contract, schemas)
            tagNames.putIfAbsent(contract.subject, null)
        }

        // the schemas of the document itself: the failures', then the tasks', their reports made schemas before the
        // components are named
        val own = linkedMapOf<String, Any?>(ERROR_BODY to ERROR_SCHEMA)
        for (contract in ordered) {
            val reports = contract.progress?.takeIf { tasks } ?: continue
            own[taskSchemaOf(contract)] = taskSchema(contract, reports.doc, schemas.schemaOf(reports.type.javaTypeOf()))
        }
        val allSchemas = LinkedHashMap<String, Any?>(schemas.components)
        own.forEach { (name, schema) -> allSchemas.putIfAbsent(name, schema) }

        val info = linkedMapOf<String, Any?>("title" to title)
        description?.let { info["description"] = it }
        license?.let { info["license"] = it }
        info["version"] = version
        val root = linkedMapOf<String, Any?>(
            "openapi" to SPEC_VERSION,
            "info" to info,
            "servers" to listOf(mapOf("url" to server)),
        )
        if (tagNames.isNotEmpty()) {
            root["tags"] = tagNames.map { (name, text) ->
                linkedMapOf<String, Any?>("name" to name).apply { text?.let { put("description", it) } }
            }
        }
        root["paths"] = paths
        root["components"] = linkedMapOf<String, Any?>("schemas" to allSchemas, "securitySchemes" to mapOf(BEARER to BEARER_SCHEME))
        val document = OpenApiDocument(root)
        customizers.forEach { it(document) }
        return document
    }

    /** The document, as JSON. */
    fun toJson(): String = document().toJson()

    // :: The actions

    private fun operationOf(contract: ActionContract<*, *, *>, schemas: OpenApiSchemas): Map<String, Any?> {
        val operation = linkedMapOf<String, Any?>(
            "tags" to listOf(contract.subject),
            "summary" to contract.summary,
            "description" to contract.description,
            "operationId" to operationIdOf(contract),
        )
        val parameters = ArrayList<Any?>()
        // the path's first, in the route's order, then the query's, in their order
        for (name in contract.routeVariables) {
            parameters += parameterOf(contract.params.first { it.location == ParamLocation.PATH && it.name == name })
        }
        contract.params.filter { it.location == ParamLocation.QUERY }.forEach { parameters += parameterOf(it) }
        val reports = contract.progress?.takeIf { tasks }
        if (reports != null) {
            parameters += linkedMapOf(
                "name" to Api.PREFER_HEADER,
                "in" to "header",
                "description" to "`${Api.RESPOND_ASYNC}` answers at once, `202`, with a task to follow at " +
                    "`Location`: its reports while it runs, then this answer",
                "schema" to mapOf("type" to "string", "enum" to listOf(Api.RESPOND_ASYNC)),
            )
        }
        if (parameters.isNotEmpty()) operation["parameters"] = parameters
        contract.body?.let { body ->
            operation["requestBody"] = linkedMapOf(
                "required" to true,
                "description" to body.doc?.takeIf { it.isNotBlank() },
                "content" to mapOf(JSON to mapOf("schema" to schemas.schemaOf(body.type.javaTypeOf()))),
            )
        }
        val responses = successOf(contract, schemas)
        if (reports != null) {
            responses["202"] = linkedMapOf(
                "description" to "Asked with `${Api.PREFER_HEADER}: ${Api.RESPOND_ASYNC}`: the task to follow",
                "headers" to linkedMapOf(
                    "Location" to mapOf("description" to "Where the task is followed", "schema" to STRING),
                    "Preference-Applied" to mapOf(
                        "description" to "`${Api.RESPOND_ASYNC}`: the preference was applied",
                        "schema" to STRING,
                    ),
                    Api.SERVER_TIMING_HEADER to TOTAL_TIMING,
                ),
                "content" to mapOf(JSON to mapOf("schema" to mapOf(REF to SCHEMAS + taskSchemaOf(contract)))),
            )
        }
        responses.putAll(failuresOf(contract, task = reports != null))
        operation["responses"] = responses
        if (!contract.public) operation["security"] = listOf(mapOf(BEARER to emptyList<String>()))
        return operation
    }

    /** What the action answers when it succeeds: its body, the bytes, or nothing; with the action's time. */
    private fun successOf(contract: ActionContract<*, *, *>, schemas: OpenApiSchemas): LinkedHashMap<String, Any?> {
        val timed = mapOf(Api.SERVER_TIMING_HEADER to ACTION_TIMING)
        val answer = contract.answer
        return when {
            answer.isNone -> linkedMapOf("204" to linkedMapOf("description" to "Done; no answer", "headers" to timed))
            answer.isBytes -> linkedMapOf(
                "200" to linkedMapOf(
                    "description" to "The bytes",
                    "headers" to timed,
                    "content" to mapOf("application/octet-stream" to mapOf("schema" to BINARY)),
                ),
            )
            else -> linkedMapOf(
                "200" to linkedMapOf(
                    "description" to "The answer",
                    "headers" to timed,
                    "content" to mapOf(JSON to mapOf("schema" to schemas.schemaOf(answer.type.javaTypeOf()))),
                ),
            )
        }
    }

    /**
     * Exactly the failures the action may answer, by status: what it declares (an action that counts its calls
     * declares `api.TOO_MANY_REQUESTS`), a refused request only when it takes one, no session only when it needs one, a
     * copy still being carried out on a write that keeps its answer, too many tasks when it may be one, and the two any
     * call may meet.
     */
    private fun failuresOf(contract: ActionContract<*, *, *>, task: Boolean): Map<String, Map<String, Any?>> {
        val failures = contract.errors.toMutableList<ApiError>()
        fun addOnce(error: Api.Error) {
            if (error !in failures) failures += error
        }
        if (contract.params.isNotEmpty() || contract.body != null) addOnce(Api.Error.INVALID_INPUT)
        if (!contract.public) addOnce(Api.Error.SESSION_EXPIRED)
        if (contract.method.isWrite && contract.keepsAnswer) addOnce(Api.Error.IN_PROGRESS)
        if (task) addOnce(Api.Error.TOO_MANY_REQUESTS)
        addOnce(Api.Error.UNAVAILABLE)
        addOnce(Api.Error.INTERNAL)
        return failures.groupBy { it.status }.toSortedMap().entries.associateTo(LinkedHashMap()) { (status, errors) ->
            status.toString() to OpenApiDocument.failure(errors.joinToString("\n\n") { "`${it.code}`: ${it.message}" })
        }
    }

    private fun parameterOf(param: br.com.wdc.framework.api.ActionParam<*>): Map<String, Any?> {
        val schema = linkedMapOf<String, Any?>("type" to param.type.schemaType)
        param.type.schemaFormat?.let { schema["format"] = it }
        param.minimum?.let { schema["minimum"] = it }
        param.maximum?.let { schema["maximum"] = it }
        param.type.pattern?.let { schema["pattern"] = it }
        // a query parameter is optional unless it says otherwise, and a list is `form`, exploded (`?id=1&id=2`), unless
        // it says otherwise: the document says neither
        return linkedMapOf<String, Any?>(
            "name" to param.name,
            "in" to if (param.location == ParamLocation.PATH) "path" else "query",
        ).apply {
            if (param.required) put("required", true)
            put("description", param.doc)
            put(
                "schema",
                if (!param.many) schema
                else linkedMapOf<String, Any?>("type" to "array", "items" to schema).apply {
                    param.maxItems?.let { put("maxItems", it) }
                },
            )
        }
    }

    // :: The tasks

    private fun taskSchema(contract: ActionContract<*, *, *>, doc: String?, report: Map<String, Any?>): Map<String, Any?> {
        val said = doc?.takeIf { it.isNotBlank() }
        return linkedMapOf(
            "type" to "object",
            "description" to "A task of ${operationIdOf(contract)}: its id, and its last report",
            "required" to listOf("task", "progress"),
            "properties" to linkedMapOf(
                "task" to mapOf("type" to "string", "description" to "The task's id"),
                "progress" to linkedMapOf(
                    "nullable" to true,
                    "description" to (if (said == null) "The last report" else "$said: the last") + "; null for none yet",
                    "allOf" to listOf(report),
                ),
            ),
        )
    }

    /** `GET /tasks/{task}`: once done, what each action followed there answers, its success and its failures. */
    private fun followOperation(reporting: List<ActionContract<*, *, *>>, schemas: OpenApiSchemas): Map<String, Any?> {
        val responses = linkedMapOf<String, Any?>(
            "202" to linkedMapOf(
                "description" to "Still running",
                "headers" to mapOf(Api.SERVER_TIMING_HEADER to TOTAL_TIMING),
                "content" to mapOf(
                    JSON to mapOf("schema" to mapOf("oneOf" to reporting.map { mapOf(REF to SCHEMAS + taskSchemaOf(it)) })),
                ),
            ),
        )
        // a copy of the request still being carried out is the request's answer, never the task's
        val inProgress = "`${Api.Error.IN_PROGRESS.code}`: ${Api.Error.IN_PROGRESS.message}"
        for (contract in reporting) {
            successOf(contract, schemas).forEach { (status, response) -> responses.putIfAbsent(status, response) }
            for ((status, response) in failuresOf(contract, task = false)) {
                if (response["description"] == inProgress) continue
                merge(responses, status, response)
            }
        }
        taskFailures(responses)
        return taskOperation("TaskFollow", "Follows a task", FOLLOW_DESCRIPTION, reporting, responses)
    }

    /** `DELETE /tasks/{task}`. */
    private fun stopOperation(reporting: List<ActionContract<*, *, *>>): Map<String, Any?> {
        val responses = linkedMapOf<String, Any?>(
            "204" to linkedMapOf(
                "description" to "Done; no answer",
                "headers" to mapOf(Api.SERVER_TIMING_HEADER to TOTAL_TIMING),
            ),
        )
        taskFailures(responses)
        return taskOperation(
            "TaskStop", "Says a task is no longer wanted",
            "Its action is told it is no longer wanted, and may stop; a task already done is dropped",
            reporting, responses,
        )
    }

    private fun taskOperation(
        id: String,
        summary: String,
        description: String,
        reporting: List<ActionContract<*, *, *>>,
        responses: Map<String, Any?>,
    ): Map<String, Any?> = linkedMapOf<String, Any?>(
        "tags" to listOf(TASKS_TAG),
        "summary" to summary,
        "description" to description,
        "operationId" to id,
        "parameters" to listOf(
            linkedMapOf(
                "name" to "task",
                "in" to "path",
                "required" to true,
                "schema" to STRING,
                "description" to "The task's id, from the answer that started it",
            ),
        ),
        "responses" to responses,
    ).apply {
        // the security of the actions followed there: a public action's task is its client's, with no token
        if (reporting.any { !it.public }) put("security", listOf(mapOf(BEARER to emptyList<String>())))
    }

    private fun taskFailures(responses: MutableMap<String, Any?>) {
        val failures = listOf(
            Api.Error.INVALID_INPUT to "an `${Api.CLIENT_ID_HEADER}` longer than ${Api.CLIENT_ID_MAX_LENGTH}",
            Api.Error.SESSION_EXPIRED to Api.Error.SESSION_EXPIRED.message,
            Api.Error.NOT_FOUND to "no such task of the caller's, or no longer kept",
        )
        for ((error, text) in failures) {
            merge(responses, error.status.toString(), OpenApiDocument.failure("`${error.code}`: $text"))
        }
    }

    /** Adds the failure [response] to [status]: a failure already there gets the other's description too. */
    private fun merge(responses: MutableMap<String, Any?>, status: String, response: Map<String, Any?>) {
        val current = responses[status] as? Map<*, *>
        if (current == null) {
            responses[status] = response
            return
        }
        val said = current["description"] as String
        val more = response["description"] as String
        if (more !in said) {
            @Suppress("UNCHECKED_CAST")
            responses[status] = (current as Map<String, Any?>) + ("description" to "$said\n\n$more")
        }
    }

    private companion object {
        /** The version of the specification the document follows: the last of the 3.0 series. */
        const val SPEC_VERSION = "3.0.3"

        const val JSON = "application/json"
        const val BEARER = "bearer"
        const val REF = "\$ref"
        const val SCHEMAS = "#/components/schemas/"
        const val ERROR_BODY = OpenApiDocument.ERROR_BODY

        /** The tag of the tasks' routes. */
        const val TASKS_TAG = "task"

        val FOLLOW_DESCRIPTION = "While it runs, `202` with its last report. Once done, the answer of its action, " +
            "success or failure, as it would have come without `${Api.PREFER_HEADER}`, kept for " +
            "${ApiTasks.KEPT.inWholeMinutes} minutes"

        val STRING: Map<String, Any?> = mapOf("type" to "string")
        val BINARY: Map<String, Any?> = mapOf("type" to "string", "format" to "binary")

        val ACTION_TIMING: Map<String, Any?> = mapOf(
            "description" to "The time the server took to carry the action out, in milliseconds: `action;dur=12.345`, followed by " +
                "the whole answer's when the web server adds it (`action;dur=12.345, total;dur=13.456`)",
            "schema" to STRING,
        )

        val TOTAL_TIMING: Map<String, Any?> = mapOf(
            "description" to "The time the server took to answer, in milliseconds: `total;dur=1.234`",
            "schema" to STRING,
        )

        val BEARER_SCHEME: Map<String, Any?> = linkedMapOf(
            "type" to "http",
            "description" to "The access token of a sign-in",
            "scheme" to "bearer",
            "bearerFormat" to "JWT",
        )

        val ERROR_SCHEMA: Map<String, Any?> = linkedMapOf(
            "type" to "object",
            "description" to "A failure: its code (`subject.NAME`), a message, and the values the message speaks of",
            "required" to listOf("code"),
            "properties" to linkedMapOf(
                "code" to mapOf(
                    "type" to "string",
                    "description" to "The failure: its subject and its name, `subject.NAME` (`purchase.INVALID_ITEM`)",
                ),
                "message" to mapOf(
                    "type" to "string",
                    "description" to "What went wrong: the failure's own text, or the detail of a refused request",
                ),
                "params" to linkedMapOf(
                    "type" to "object",
                    "additionalProperties" to STRING,
                    "description" to "The values the message speaks of, by name (`seconds` to wait, on a 429)",
                ),
            ),
        )

        /** The action's class name (`ProductQuery`): the contract is its companion object. */
        fun operationIdOf(contract: ActionContract<*, *, *>): String =
            contract::class.java.enclosingClass?.simpleName ?: contract::class.java.simpleName

        /** The name of the schema of [contract]'s task: `ProductImageUpdateTask`. */
        fun taskSchemaOf(contract: ActionContract<*, *, *>): String = operationIdOf(contract) + "Task"

        @OptIn(ExperimentalStdlibApi::class)
        fun kotlin.reflect.KType.javaTypeOf(): java.lang.reflect.Type = javaType
    }
}

/**
 * An OpenAPI document as a JSON tree, for a customizer of the [OpenApiWriter] to add what is not an action: a route
 * ([path]), a schema ([schema]).
 */
class OpenApiDocument internal constructor(private val root: LinkedHashMap<String, Any?>) {

    /** The document as it stands: maps, lists, texts, numbers and booleans. */
    val tree: Map<String, Any?> get() = root

    /**
     * Adds the route [path] (`/image/product/{productId}.png`), its item as OpenAPI writes it (an operation by method,
     * and its own `servers` when it is not under the document's server). A path already there is refused.
     */
    fun path(path: String, item: Map<String, Any?>) {
        @Suppress("UNCHECKED_CAST")
        val paths = root.getValue("paths") as MutableMap<String, Any?>
        require(path !in paths) { "The document has $path already" }
        paths[path] = item
    }

    /** Adds the schema [name] to the components (`#/components/schemas/<name>`); a name already there is refused. */
    fun schema(name: String, schema: Map<String, Any?>) {
        @Suppress("UNCHECKED_CAST")
        val components = root.getValue("components") as MutableMap<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val schemas = components.getOrPut("schemas") { LinkedHashMap<String, Any?>() } as MutableMap<String, Any?>
        require(name !in schemas) { "The document has the schema $name already" }
        schemas[name] = schema
    }

    /** The document, as JSON: indented two spaces a level, as it is committed. */
    fun toJson(): String = OpenApiJson.write(root)

    companion object {
        /** The schema every failure's body has: `{"code", "message", "params"}`. */
        const val ERROR_BODY = "ApiErrorBody"

        /** A failure's response, [description] its text, with the body every failure has ([ERROR_BODY]). */
        fun failure(description: String): Map<String, Any?> = linkedMapOf(
            "description" to description,
            "content" to mapOf("application/json" to mapOf("schema" to mapOf("\$ref" to "#/components/schemas/$ERROR_BODY"))),
        )
    }
}
