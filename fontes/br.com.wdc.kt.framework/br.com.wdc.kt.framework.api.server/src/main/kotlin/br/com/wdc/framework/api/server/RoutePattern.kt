package br.com.wdc.framework.api.server

/**
 * A route of an action, as `/products/{productId}/price`: fixed segments and variable ones, each of which matches any
 * one segment. A path is read by its segments, so an empty one (`//`, a slash at the end) counts for none, as the web
 * server reads it.
 */
internal class RoutePattern(val route: String) {

    private val segments: List<String> = split(route)

    /** How many variable segments it has: of two routes that match, the one with fewer wins. */
    val variables: Int = segments.count(::isVariable)

    /** The values of the variable segments, still percent-encoded, when [path] matches; `null` when it does not. */
    fun match(path: String): Map<String, String>? {
        val parts = split(path)
        if (parts.size != segments.size) return null
        val values = LinkedHashMap<String, String>()
        for ((i, segment) in segments.withIndex()) {
            if (isVariable(segment)) {
                values[segment.substring(1, segment.length - 1)] = parts[i]
            } else if (segment != parts[i]) {
                return null
            }
        }
        return values
    }

    override fun toString(): String = route

    private companion object {
        fun isVariable(segment: String) = segment.startsWith("{") && segment.endsWith("}")

        fun split(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }
    }
}
