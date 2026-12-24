package br.com.wdc.framework.rest

/**
 * The CORS policy that [Cors] applies: which origins may read the answers, with or without credentials. A request
 * from the server's own origin passes untouched, and one from an origin not allowed is answered without the CORS
 * headers. The preflight (`OPTIONS`) is answered before the routes and security, naming [allowMethods] and accepting
 * the headers the browser asks for; an `OPTIONS` without a route answers 204. Each entry of [allowOrigins] is an
 * origin ([Cors.refusalOf]).
 */
class CorsOptions {
    internal val origins = ArrayList<String>()
    internal var anyOrigin = false

    /** `Access-Control-Allow-Credentials`. Doesn't combine with any origin: use [reflectClientOrigin]. */
    var allowCredentials: Boolean = false

    /** Returns the request's origin as allowed — "any origin" with credentials. */
    var reflectClientOrigin: Boolean = false

    /**
     * `Access-Control-Max-Age`, in seconds: how long the browser keeps a preflight's answer, 10 minutes unless set.
     * Negative = not sent (the browser's own default, 5 seconds in most).
     */
    var maxAge: Int = 600

    /**
     * `Access-Control-Allow-Methods`: the methods a preflight says the server takes, whatever the browser asked for. The
     * routes still answer 405 to a method they do not take.
     */
    val allowMethods = arrayListOf("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")

    /** Paths the rule applies to, in Javalin's format. */
    var path: String = "*"

    val exposedHeaders = ArrayList<String>()

    fun anyOrigin() {
        anyOrigin = true
    }

    fun allowOrigins(vararg origins: String) {
        this.origins += origins
    }
}

/** Response compression. */
class CompressionOptions {
    /** Gzip level, from 1 to 9. */
    var gzipLevel: Int = 6

    /** Responses smaller than this go out uncompressed. The default is Spring Boot's (2 KB). */
    var minSize: Int = 2048

    /** Only these types are compressed; empty = Javalin's (all except images, video and archives). */
    val mimeTypes = ArrayList<String>()

    companion object {
        /** The types Spring Boot compresses by default. */
        val SPRING_MIME_TYPES = listOf(
            "text/html", "text/xml", "text/plain", "text/css", "text/javascript", "application/javascript",
            "application/json", "application/xml",
        )
    }
}
