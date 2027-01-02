package br.com.wdc.store.backend.controller

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.store.domain.StoreConfig
import io.javalin.config.JavalinConfig
import io.javalin.http.Context
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration

/**
 * Endpoint that proxies and caches the external web resources the pages load (CDN scripts, fonts, CSS), from the hosts
 * it is given alone (`[server] webCache.hosts`, [DEFAULT_HOSTS] by default).
 *
 * Route: GET /web-cache/{*url} where url is the full original URL (without scheme prefix). A host outside the list,
 * and a path with a `.` or `..` segment, are answered `404`; a redirect is followed only to a listed host, over https,
 * at most [MAX_REDIRECTS] times.
 *
 * On first request the file is downloaded from the original source and stored under `data/web-cache/<host>/<path>`.
 * Subsequent requests are served directly from disk.
 */
class WebCacheController internal constructor(
    private val cacheDir: Path,
    hosts: Collection<String>,
    private val fetcher: Fetcher,
) {

    /** What a download asks of the network: one request, with no redirect followed. */
    internal fun interface Fetcher {
        fun fetch(uri: URI): Fetched
    }

    /** One answer: its status, the `Location` of a redirect (`null` for none), and its body. */
    internal data class Fetched(val status: Int, val location: String?, val body: InputStream)

    private val hosts: Set<String> = hosts.map { it.lowercase() }.toSet()

    internal fun handle(ctx: Context) {
        // Extract everything after "/web-cache/"
        val encodedUrl = ctx.path().substring("/web-cache/".length)
        if (encodedUrl.isEmpty()) {
            ctx.status(400).result("Missing URL")
            return
        }

        // Extract host from URL path (first segment): one of the list, and a path with no dot segment
        val firstSlash = encodedUrl.indexOf('/')
        val host = (if (firstSlash > 0) encodedUrl.substring(0, firstSlash) else encodedUrl).lowercase()
        if (host !in hosts || hasDotSegment(encodedUrl)) {
            ctx.status(404).result("Not found")
            return
        }

        val queryString = ctx.queryString()
        val sourceUrl = "https://" + encodedUrl + (if (queryString != null) "?$queryString" else "")

        // Derive local cache path from URL (host + path + query hash)
        val localPath = resolveCachePath(encodedUrl, queryString)

        try {
            if (!Files.exists(localPath)) {
                downloadAndCache(sourceUrl, localPath)
            }

            val contentType = guessContentType(localPath.fileName.toString())
            ctx.contentType(contentType)

            // For CSS and JS module files, rewrite URLs so sub-resources also go through cache
            if (contentType.startsWith("text/css") || contentType.startsWith("application/javascript")) {
                ctx.header("Cache-Control", "public, max-age=86400")
                var content = Files.readString(localPath)
                // Rewrite full URLs: https://host/path → /web-cache/host/path
                content = content.replace("https://", "/web-cache/")
                // Rewrite absolute path imports from the same host: "/path" → "/web-cache/host/path"
                // Handles jspm.dev pattern: import "/npm:..." → import "/web-cache/jspm.dev/npm:..."
                content = rewriteAbsoluteImports(content, host)
                ctx.result(content)
            } else {
                ctx.header("Cache-Control", "public, max-age=31536000, immutable")
                ctx.result(Files.newInputStream(localPath))
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            LOG.error("Web cache interrupted for: {}", sourceUrl, e)
            ctx.status(502).result("Failed to fetch resource")
        } catch (e: Exception) {
            LOG.error("Web cache error for: {}", sourceUrl, e)
            ctx.status(502).result("Failed to fetch resource")
        }
    }

    private fun downloadAndCache(sourceUrl: String, localPath: Path) {
        LOG.info("Downloading and caching: {}", sourceUrl)

        var uri = URI.create(sourceUrl)
        var redirects = 0
        while (true) {
            val fetched = fetcher.fetch(uri)
            fetched.body.use { body ->
                if (fetched.status in 300..399 && fetched.location != null) {
                    if (redirects == MAX_REDIRECTS) {
                        throw IOException("Too many redirects fetching $sourceUrl")
                    }
                    uri = uri.resolve(fetched.location)
                    if (!"https".equals(uri.scheme, ignoreCase = true) || uri.host == null ||
                        uri.host.lowercase() !in hosts
                    ) {
                        throw IOException("A redirect off the cached hosts, fetching $sourceUrl: $uri")
                    }
                    redirects++
                    return@use
                }
                if (fetched.status !in 200..299) {
                    throw IOException("HTTP ${fetched.status} fetching $sourceUrl")
                }
                Files.createDirectories(localPath.parent)
                Files.copy(body, localPath, StandardCopyOption.REPLACE_EXISTING)
                return
            }
        }
    }

    private fun resolveCachePath(urlPath: String, queryString: String?): Path {
        // Sanitize the characters a file name may not hold (a dot segment was refused before)
        val sanitized = urlPath.replace(UNSAFE_CHARACTERS, "_")
        var path = cacheDir.resolve(sanitized)

        // If the path has no recognized file extension, it's a bare package import (e.g., npm:lit@2, base@0.40)
        // Store as _index.js inside a directory to avoid file/directory conflicts
        var fileName = path.fileName.toString()
        if (!hasFileExtension(fileName)) {
            path = path.resolve("_index.js")
        }

        // If there's a query string, encode it into the filename
        if (!queryString.isNullOrEmpty()) {
            fileName = path.fileName.toString()
            val queryHash = Integer.toHexString(queryString.hashCode())
            val dotIdx = fileName.lastIndexOf('.')
            fileName = if (dotIdx > 0) {
                fileName.substring(0, dotIdx) + "_" + queryHash + fileName.substring(dotIdx)
            } else {
                fileName + "_" + queryHash
            }
            path = path.parent.resolve(fileName)
        }

        // Ensure the resolved path stays within cacheDir (path traversal protection)
        if (!path.normalize().startsWith(cacheDir.normalize())) {
            throw SecurityException("Path traversal attempt detected")
        }

        return path
    }

    companion object {
        /** The hosts the Store's pages load from: the CDN of their scripts, Google's fonts and their files, jspm. */
        val DEFAULT_HOSTS: List<String> = listOf("cdn.jsdelivr.net", "fonts.googleapis.com", "fonts.gstatic.com", "jspm.dev")

        /** The redirects a download follows, each to a listed host. */
        internal const val MAX_REDIRECTS = 5

        private val LOG = Log.getLogger("WebCacheController")

        private val UNSAFE_CHARACTERS = Regex("[<>:\"|?*]")

        private val CONTENT_TYPES = mapOf(
            ".js" to "application/javascript; charset=utf-8",
            ".mjs" to "application/javascript; charset=utf-8",
            ".css" to "text/css; charset=utf-8",
            ".html" to "text/html; charset=utf-8",
            ".json" to "application/json; charset=utf-8",
            ".woff" to "font/woff",
            ".woff2" to "font/woff2",
            ".ttf" to "font/ttf",
            ".otf" to "font/otf",
            ".eot" to "application/vnd.ms-fontobject",
            ".svg" to "image/svg+xml",
            ".png" to "image/png",
            ".jpg" to "image/jpeg",
            ".gif" to "image/gif",
            ".ico" to "image/x-icon",
            ".map" to "application/json",
        )

        /** The cache under `data/web-cache`, for [hosts] (empty: [DEFAULT_HOSTS]). */
        fun configure(config: JavalinConfig, hosts: List<String>) {
            configure(
                config,
                WebCacheController(
                    checkNotNull(StoreConfig.dataDir) { "Work directory not set" }.resolve("web-cache"),
                    hosts.ifEmpty { DEFAULT_HOSTS },
                    httpFetcher(),
                ),
            )
        }

        internal fun configure(config: JavalinConfig, controller: WebCacheController) {
            // Use a before handler to intercept all /web-cache/ paths (multi-segment)
            config.routes.before { ctx ->
                if (ctx.path().startsWith("/web-cache/")) {
                    controller.handle(ctx)
                    ctx.skipRemainingHandlers()
                }
            }
        }

        /** Fetches over the network, one request at a time, following no redirect. */
        internal fun httpFetcher(): Fetcher {
            val client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(15))
                .build()
            return Fetcher { uri ->
                val request = HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(Duration.ofSeconds(30))
                    .header("User-Agent", "Mozilla/5.0 (compatible; WDC-WebCache/1.0)")
                    .GET()
                    .build()
                val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
                Fetched(response.statusCode(), response.headers().firstValue("Location").orElse(null), response.body())
            }
        }

        /** Whether a segment of the path is `.` or `..`, plain or percent-encoded. */
        internal fun hasDotSegment(path: String): Boolean {
            for (segment in path.split("/")) {
                val decoded = segment.replace("%2e", ".").replace("%2E", ".")
                if (decoded == "." || decoded == "..") {
                    return true
                }
            }
            return false
        }

        private fun guessContentType(filename: String): String {
            val dot = filename.lastIndexOf('.')
            if (dot > 0) {
                val ext = filename.substring(dot).lowercase()
                // Handle hashed filenames (e.g., "elements_abc123.js")
                CONTENT_TYPES[ext]?.let { return it }
            }
            return "application/octet-stream"
        }

        /** Checks if a filename ends with a recognized file extension (not just any dot like version numbers). */
        private fun hasFileExtension(fileName: String): Boolean {
            val lastDot = fileName.lastIndexOf('.')
            if (lastDot <= 0) {
                return false
            }
            val ext = fileName.substring(lastDot).lowercase()
            // Known web resource extensions
            return ext in CONTENT_TYPES
        }

        /**
         * Rewrites absolute path imports for JS modules from jspm.dev.
         *
         * jspm.dev uses: import "/npm:@spectrum..." → import "/web-cache/jspm.dev/npm:@spectrum..."
         * Only rewrites paths starting with /npm: to avoid breaking other JS code.
         */
        private fun rewriteAbsoluteImports(content: String, host: String): String {
            if (host != "jspm.dev") {
                return content
            }
            val prefix = "/web-cache/$host"
            // Only rewrite "/npm: and '/npm: patterns (jspm.dev module imports)
            return content.replace("\"/npm:", "\"$prefix/npm:").replace("'/npm:", "'$prefix/npm:")
        }
    }
}
