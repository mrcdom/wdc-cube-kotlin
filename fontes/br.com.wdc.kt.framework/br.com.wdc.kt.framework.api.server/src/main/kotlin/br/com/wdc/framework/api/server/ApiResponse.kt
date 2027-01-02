package br.com.wdc.framework.api.server

/**
 * The answer of the [ApiDispatcher], for the web server to send as it is.
 *
 * @param status the HTTP status
 * @param contentType the content type; `null` when there is no body
 * @param body the body; empty when there is none
 * @param headers the other headers, by name
 */
class ApiResponse(
    val status: Int,
    val contentType: String?,
    val body: ByteArray,
    val headers: Map<String, String>,
) {
    /** The header [name], whatever its case; `null` when the answer has none. */
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    /** This answer with [name] set to [value], in place of one of the same name in any case. */
    fun withHeader(name: String, value: String): ApiResponse =
        ApiResponse(status, contentType, body, headers.filterKeys { !it.equals(name, ignoreCase = true) } + (name to value))

    override fun toString(): String = "$status ${body.decodeToString()}"
}
