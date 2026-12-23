package br.com.wdc.framework.rest

import io.javalin.http.Context

/**
 * Cache and security headers on every API response ([RestApi.Builder.securityHeaders]): success, mapped error,
 * refusal by authentication or rule, 404/405 handled by the library and the CORS preflight.
 *
 * ```kotlin
 * securityHeaders {
 *     headers["X-Frame-Options"] = "SAMEORIGIN"
 *     headers["Strict-Transport-Security"] = "max-age=31536000"
 * }
 * ```
 */
class SecurityHeadersOptions {

    /**
     * Writes `Cache-Control: no-store` on responses whose route didn't set its own `Cache-Control`: an answer, such as
     * the tokens of a sign-in, is kept by no cache. A route that wants caching writes its own (`call.header(…)` or in
     * the [RestResponse] headers).
     */
    var noCache: Boolean = true

    /**
     * Always written, replacing whatever the route set under the same name. Change a value, add or remove headers
     * freely. No `Strict-Transport-Security` by default: behind a proxy that terminates TLS, the request arrives
     * over HTTP.
     */
    val headers: MutableMap<String, String> = linkedMapOf(
        "X-Content-Type-Options" to "nosniff",
        "X-Frame-Options" to "DENY",
        "Referrer-Policy" to "no-referrer",
    )

    internal fun writeTo(ctx: Context) {
        if (noCache && ctx.res().getHeader(CACHE_CONTROL) == null) {
            ctx.header(CACHE_CONTROL, "no-store")
        }
        headers.forEach { (name, value) -> ctx.header(name, value) }
    }

    private companion object {
        const val CACHE_CONTROL = "Cache-Control"
    }
}
