package br.com.wdc.framework.api.server

/**
 * A request to the API, as the web server gives it to the [ApiDispatcher].
 *
 * @param method the HTTP method
 * @param path the path under the API's base, still percent-encoded (`/products/7`)
 * @param query the query parameters, decoded, each with its values in the order they came
 * @param header the value of a header, by its name in any case; `null` when it did not come
 * @param body the body, received whole; empty when there is none
 * @param clientAddress the address of whoever called, for what an action counts per address
 */
class ApiRequest(
    val method: String,
    val path: String,
    val query: Map<String, List<String>>,
    val header: (name: String) -> String?,
    val body: ByteArray,
    val clientAddress: String?,
)
