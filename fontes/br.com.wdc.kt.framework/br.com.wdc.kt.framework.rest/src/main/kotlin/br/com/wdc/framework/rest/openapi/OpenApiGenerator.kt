package br.com.wdc.framework.rest.openapi

import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.RestRoute
import com.google.gson.GsonBuilder
import java.lang.reflect.Type

/**
 * Builds the OpenAPI document from the registered routes. A route without [OperationDoc] is included too, with the
 * verb, the path, the path parameters and the security — the document never fails to list a served route.
 *
 * Each operation's security comes from the registration: one that needs a credential lists the scheme
 * (`security: [{bearer: []}]`); a public one (`permitAll` list or `public = true`) lists none.
 */
internal class OpenApiGenerator(private val api: RestApi, private val config: OpenApiConfig) {

    private val schemas = SchemaGenerator(api.json.options.fieldNaming)

    fun document(): Map<String, Any?> {
        val paths = LinkedHashMap<String, MutableMap<String, Any?>>()
        val base = config.basePath?.trimEnd('/')?.takeIf { it.isNotEmpty() }
        // the servers as configured ("/" when none), each with the base after it when there is one
        val roots = config.servers.map { it.trimEnd('/') }.ifEmpty { listOf("") }
        val underKeys = HashSet<String>()
        val outsideKeys = HashSet<String>()
        for (route in api.routes) {
            if (route.hidden) continue
            val path = openApiPath(route.path)
            val under = base != null && path.startsWith("$base/")
            val key = if (under) path.removePrefix(base!!) else path
            check(key !in (if (under) outsideKeys else underKeys)) {
                "${if (under) key else "$base$key"} and $path are written alike once $base is taken off: rename one"
            }
            (if (under) underKeys else outsideKeys) += key
            val item = paths.getOrPut(key) { LinkedHashMap() }
            // a path outside the API's base says where it is
            if (base != null && !under) item["servers"] = roots.map { mapOf("url" to it.ifEmpty { "/" }) }
            item[route.method.lowercase()] = operation(route)
        }

        val tags = LinkedHashMap<String, String?>(config.tags)
        api.routes.flatMap { it.doc?.tags ?: emptyList() }.forEach { tags.putIfAbsent(it, null) }

        // the operations' own schemas, their types made schemas before the components are named
        val routeSchemas = LinkedHashMap<String, Any?>()
        api.routes.forEach { route ->
            route.doc?.schemas?.forEach { (name, schema) -> routeSchemas.putIfAbsent(name, typed(schema)) }
        }
        val components = LinkedHashMap<String, Any?>()
        val allSchemas = LinkedHashMap<String, Any?>(config.schemas)
        schemas.components.forEach { (name, schema) -> allSchemas.putIfAbsent(name, schema) }
        routeSchemas.forEach { (name, schema) -> allSchemas.putIfAbsent(name, schema) }
        if (allSchemas.isNotEmpty()) components["schemas"] = allSchemas
        if (config.parameters.isNotEmpty()) components["parameters"] = config.parameters
        config.securityScheme?.let { (name, scheme) -> components["securitySchemes"] = mapOf(name to scheme) }

        val info = linkedMapOf<String, Any?>("title" to config.title, "version" to config.version)
        config.description?.let { info["description"] = it }
        info.putAll(config.info)

        val document = linkedMapOf<String, Any?>("openapi" to config.openapiVersion, "info" to info)
        val servers = if (base != null) roots.map { it + base } else config.servers
        if (servers.isNotEmpty()) document["servers"] = servers.map { mapOf("url" to it) }
        if (tags.isNotEmpty()) {
            document["tags"] = tags.map { (name, description) -> linkedMapOf<String, Any?>("name" to name).apply { description?.let { put("description", it) } } }
        }
        document["paths"] = paths
        if (components.isNotEmpty()) document["components"] = components
        document.putAll(config.raw)
        return document
    }

    private fun operation(route: RestRoute): Map<String, Any?> {
        val doc = route.doc ?: OperationDoc()
        val op = LinkedHashMap<String, Any?>()
        if (doc.tags.isNotEmpty()) op["tags"] = doc.tags.distinct()
        op["summary"] = doc.summary ?: "${route.method} ${route.path}"
        doc.description?.let { op["description"] = it }
        doc.operationId?.let { op["operationId"] = it }
        if (doc.deprecated) op["deprecated"] = true

        val parameters = ArrayList<Any?>()
        // each path variable once: the one the operation describes (typed, or written as it is), or a plain string
        for (name in pathParameters(route.path)) {
            val explicit = doc.parameters.firstOrNull { isPath(it, name) }
            parameters += when (explicit) {
                is ParameterDoc -> parameter(explicit)
                null -> parameter(ParameterDoc(name, "path", String::class.java, null, true))
                else -> explicit
            }
        }
        for (p in doc.parameters) {
            if (pathParameters(route.path).any { isPath(p, it) }) continue
            when (p) {
                is ParameterDoc -> if (p.location != "path") parameters += parameter(p)
                else -> parameters += p
            }
        }
        if (parameters.isNotEmpty()) op["parameters"] = parameters

        doc.requestBody?.let { body ->
            op["requestBody"] = linkedMapOf<String, Any?>("required" to doc.requestBodyRequired).apply {
                doc.requestBodyDescription?.let { put("description", it) }
                put("content", mapOf(doc.requestContentType to mapOf("schema" to schema(body))))
            }
        }

        val responses = LinkedHashMap<String, Any?>()
        for ((status, response) in doc.responses) {
            responses[status] = when (response) {
                is ResponseDoc -> linkedMapOf<String, Any?>("description" to response.description).apply {
                    if (response.headers.isNotEmpty()) put("headers", response.headers)
                    response.schema?.let { put("content", mapOf(response.contentType to mapOf("schema" to schema(it)))) }
                }
                else -> response
            }
        }
        if (responses.isEmpty()) responses["200"] = mapOf("description" to "OK")
        op["responses"] = responses

        // the security of each operation: the scheme on one that needs a credential, none on a public one
        val public = doc.requiresAuthentication?.not() ?: isPublic(route)
        if (api.security != null && !public) {
            config.securityScheme?.let { (name, _) -> op["security"] = listOf(mapOf(name to emptyList<String>())) }
        }
        op.putAll(doc.raw)
        return op
    }

    private fun isPath(parameter: Any, name: String): Boolean = when (parameter) {
        is ParameterDoc -> parameter.location == "path" && parameter.name == name
        is Map<*, *> -> parameter["in"] == "path" && parameter["name"] == name
        else -> false
    }

    private fun isPublic(route: RestRoute): Boolean {
        val security = api.security ?: return true
        // the path template is matched as a concrete path: `{id}` is any segment
        return route.public || security.isPublic(route.method, route.path.replace(Regex("\\{[^}]+}"), "x").replace(Regex("<[^>]+>"), "x"))
    }

    /** A parameter; `required` only when it is, false being the specification's default. */
    private fun parameter(p: ParameterDoc): Map<String, Any?> = linkedMapOf<String, Any?>("name" to p.name, "in" to p.location).apply {
        if (p.required) put("required", true)
        put("schema", schemas.schemaOf(p.type))
        p.description?.let { put("description", it) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun schema(value: Any): Any? = when (value) {
        is Map<*, *> -> typed(value)
        is Type -> schemas.schemaOf(value)
        is kotlin.reflect.KClass<*> -> schemas.schemaOf(value.java)
        else -> throw IllegalArgumentException("Unrecognized schema: $value")
    }

    /** A schema written as it goes, with each type in it (a value of a map or of a list) made its schema. */
    private fun typed(value: Any?): Any? = when (value) {
        is Map<*, *> -> value.mapValuesTo(LinkedHashMap()) { typed(it.value) }
        is List<*> -> value.map { typed(it) }
        is Type -> schemas.schemaOf(value)
        is kotlin.reflect.KClass<*> -> schemas.schemaOf(value.java)
        else -> value
    }

    companion object {
        private val PATH_PARAM = Regex("[{<]([^}>]+)[}>]")

        fun openApiPath(path: String): String = path.replace(PATH_PARAM) { "{${it.groupValues[1]}}" }

        fun pathParameters(path: String): List<String> = PATH_PARAM.findAll(path).map { it.groupValues[1] }.toList()

        fun toJson(document: Map<String, Any?>): String =
            GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(document)
    }
}
