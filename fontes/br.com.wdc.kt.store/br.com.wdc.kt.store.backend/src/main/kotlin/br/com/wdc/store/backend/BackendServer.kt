package br.com.wdc.store.backend

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.log.Slf4jLogFactory
import br.com.wdc.framework.commons.net.TrustedProxies
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.rest.ClientAddress
import br.com.wdc.framework.rest.Cors
import br.com.wdc.framework.rest.CorsSettings
import br.com.wdc.framework.rest.JavalinApiRoutes
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.store.api.product.ProductImageUpdate
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.framework.domain.config.AppConfig
import br.com.wdc.store.backend.controller.DevDbResetController
import br.com.wdc.store.backend.controller.DevGcController
import br.com.wdc.store.backend.controller.DevHeapController
import br.com.wdc.store.backend.controller.DevReloadController
import br.com.wdc.store.backend.controller.ImageController
import br.com.wdc.store.backend.controller.LandingPageController
import br.com.wdc.store.backend.controller.WebCacheController
import br.com.wdc.store.view.remote.RemoteHostBootstrap
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import io.javalin.Javalin
import io.javalin.config.JavalinConfig
import io.javalin.http.Context
import io.javalin.http.HandlerType
import io.javalin.http.staticfiles.Location
import jakarta.servlet.DispatcherType
import org.eclipse.jetty.ee10.servlet.FilterHolder
import java.util.EnumSet
import io.javalin.json.JsonMapper
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.lang.reflect.Type
import java.net.URLDecoder
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.time.Duration
import kotlin.system.exitProcess

/**
 * The Javalin HTTP server of the WDC Store: serves the web frontends from `work/deployment`, the remote host's
 * WebSocket sessions, the REST API of the actions (`/api`, with its `/openapi.json`) and the product images. Its
 * configuration is the work directory's ([StoreConfig.config]), loaded before it is made.
 */
class BackendServer(
    private val port: Int = DEFAULT_PORT,
    private val devMode: Boolean = false,
    private val corsSettings: CorsSettings = CorsSettings(false, DEFAULT_ALLOWED_HOSTS, true),
) {

    companion object {
        private var LOG = Log.getLogger("BackendServer")

        /**
         * The largest request body: the largest image in Base64 (four bytes for every three), with room for the rest of
         * the JSON. A larger one is a 413. The proxy in front takes as much (`client_max_body_size` in the compose
         * setup's nginx.conf).
         */
        internal const val MAX_REQUEST_SIZE: Long = ProductImageUpdate.MAX_IMAGE * 4L / 3 + 64 * 1024

        private const val STATIC_FILES_DIR = "/META-INF/resources"
        private const val STATIC_IMAGES_FILES_DIR = "$STATIC_FILES_DIR/images"
        private const val STATIC_HOSTED_IMAGE_PATH = "/images"

        private const val DEFAULT_PORT = 8080

        /**
         * CORS allowlist applied when `server.cors.allowAll` is `false`. Covers the Tauri desktop app (its three origin
         * schemes), Android WebView and local dev hosts.
         */
        internal val DEFAULT_ALLOWED_HOSTS = listOf(
            "tauri://localhost", "https://tauri.localhost", "http://tauri.localhost",
            "http://localhost:8080", "http://store-wdc.localhost:8080",
        )

        /**
         * Resolves the CORS policy from configuration (section `[server]`):
         * - `cors.allowAll` — when `true`, any origin may read the answers, without credentials (development). Default
         *   `false`.
         * - `cors.allowedHosts` — the allowlist used when `allowAll` is `false`. When absent/blank, falls back to
         *   [DEFAULT_ALLOWED_HOSTS].
         * - `cors.allowCredentials` — whether to allow cookies/auth headers cross-origin. Default `true`, and `false`
         *   with `allowAll`, which refuses it.
         *
         * @throws IllegalArgumentException for a policy [CorsSettings] refuses, naming `server.cors`
         */
        internal fun resolveCorsSettings(config: AppConfig): CorsSettings {
            val allowAll = config.getBoolean("server.cors.allowAll", false)
            val allowCredentials = config.getBoolean("server.cors.allowCredentials", !allowAll)
            // a TOML list or a comma-separated text, each entry trimmed of its quotes
            val listed = config.getList("server.cors.allowedHosts")
            val allowedHosts = listed.ifEmpty { DEFAULT_ALLOWED_HOSTS }
            try {
                return CorsSettings(allowAll, allowedHosts, allowCredentials)
            } catch (refused: IllegalArgumentException) {
                throw IllegalArgumentException("server.cors: ${refused.message}", refused)
            }
        }

        /**
         * The names of [path], as the request wrote it (`/<context>/…`), each decoded on its own, or none when one
         * cannot be: the servlet's `pathInfo` throws for an encoded slash or percent sign. A `+` is itself in a path.
         */
        private fun segmentsOf(path: String): List<String> = try {
            path.removePrefix("/").split('/').map { URLDecoder.decode(it.replace("+", "%2B"), Charsets.UTF_8) }
        } catch (_: IllegalArgumentException) {
            listOf()
        }

        /**
         * Whether [path] (`/<context>/…`, still encoded) is a file some context of [deployment] holds, whatever its
         * extension: the static files serve it. A path with an encoded slash or an empty segment is none. A hidden file
         * does not get here (`refuseHiddenFile`).
         */
        internal fun isDeployedFile(deployment: Path, path: String): Boolean {
            val segments = segmentsOf(path)
            if (segments.isEmpty() || segments.any { it.isEmpty() || it == "." || it == ".." || '/' in it || '\\' in it }) return false
            return try {
                Files.isRegularFile(segments.fold(deployment, Path::resolve))
            } catch (_: InvalidPathException) {
                false
            }
        }

        /** The extensions for which a missing file is answered 404, not with the page: those a page's bundle has. */
        private fun isStaticResource(path: String): Boolean {
            return path.endsWith(".js") ||
                    path.endsWith(".mjs") ||
                    path.endsWith(".wasm") ||
                    path.endsWith(".css") ||
                    path.endsWith(".html") ||
                    path.endsWith(".json") ||
                    path.endsWith(".map") ||
                    path.endsWith(".png") ||
                    path.endsWith(".jpg") ||
                    path.endsWith(".gif") ||
                    path.endsWith(".svg") ||
                    path.endsWith(".woff") ||
                    path.endsWith(".woff2") ||
                    path.endsWith(".ttf") ||
                    path.endsWith(".otf") ||
                    path == "/"
        }

        @JvmStatic
        fun main(args: Array<String>) {
            // a server shows nothing: the product images are scaled without a display
            if (System.getProperty("java.awt.headless") == null) {
                System.setProperty("java.awt.headless", "true")
            }
            try {
                doMain(args)
            } catch (t: Throwable) {
                // a start that fails ends the process: a thread it started would keep it alive, serving nothing
                t.printStackTrace(System.err)
                System.exit(1)
            }
        }

        fun doMain(args: Array<String>) {
            JsonOutputFactory.installCommon()
            JsonInputFactory.installCommon()

            // The work directory is mandatory: the configuration, the log and the runtime folders come from it.
            val workDir = try {
                StoreConfig.resolveWorkDir(args, System.getenv())
            } catch (e: IllegalStateException) {
                System.err.println(e.message)
                exitProcess(2)
            }
            val logging = LogBootstrap.initialize(workDir)
            Log.setFactory(Slf4jLogFactory())
            LOG = Log.getLogger("BackendServer")
            LOG.info(
                "Logging configured from {}",
                logging ?: "the built-in configuration, to the console: there is no ${LogBootstrap.CONFIG_FILE}",
            )

            val config = StoreConfig.Internals.load(workDir)
            LOG.info("Work directory: {}", workDir)
            var port = config.getInt("server.port", DEFAULT_PORT)

            // Parse port from command line arguments if provided (overrides config)
            val rest = StoreConfig.withoutWorkDir(args)
            if (rest.isNotEmpty()) {
                try {
                    port = rest[0].toInt()
                } catch (_: NumberFormatException) {
                    LOG.warn("Invalid port number: {}, using {}", rest[0], port)
                }
            }

            // Check for port environment variable (overrides config and args)
            val portEnv = System.getenv("SERVER_PORT")
            if (!portEnv.isNullOrBlank()) {
                try {
                    port = portEnv.toInt()
                } catch (_: NumberFormatException) {
                    LOG.warn("Invalid SERVER_PORT environment variable: {}, using {}", portEnv, port)
                }
            }

            LOG.info("Starting the WDC Store server on port {}", port)

            val devMode = config.getBoolean("server.devMode", false)
            val corsSettings = resolveCorsSettings(config)
            val server = BackendServer(port, devMode, corsSettings)

            // Graceful shutdown on JVM termination: also of a start that failed, which the clean-up undoes
            Runtime.getRuntime().addShutdownHook(Thread {
                LOG.info("Shutdown signal received")
                server.stop()
            })

            server.start()

            try {
                Thread.currentThread().join()
            } catch (_: InterruptedException) {
                LOG.info("Main thread interrupted")
                server.stop()
            }
        }
    }

    private val cleanUp = Defer()

    /** The remote views' host of this server. */
    private val remoteHost = RemoteHostBootstrap()
    private val businessContext = BusinessContext(remoteHost)

    /**
     * The proxies in front whose `X-Real-IP` names the client (`server.trustedProxies`: addresses and CIDR ranges),
     * for the REST and the remote views alike; none by default, and then the connection's address is the client's.
     */
    private val trustedProxies = TrustedProxies(StoreConfig.config?.getList("server.trustedProxies") ?: listOf())
    /** The deployed frontend contexts (`deployment/<context>`), found when the server is configured. */
    private val deployedContexts = ArrayList<String>()
    private var app: Javalin? = null

    private fun createJavalinApp(): Javalin {
        val gson = Gson()
        val gsonMapper = object : JsonMapper {
            override fun <T : Any> fromJsonString(json: String, targetType: Type): T {
                return gson.fromJson(json, targetType)
            }
            override fun toJsonString(obj: Any, type: Type): String {
                return gson.toJson(obj, type)
            }
            override fun toJsonStream(obj: Any, type: Type): InputStream {
                return ByteArrayInputStream(toJsonString(obj, type).toByteArray())
            }
        }

        return Javalin.create { config ->
            config.jsonMapper(gsonMapper)
            config.concurrency.useVirtualThreads = true
            // what ctx.ip() answers, and so what the sign-in's limit counts: the client, also behind a proxy
            ClientAddress.install(config, trustedProxies)

            config.jetty.modifyWebSocketServletFactory { wsFactory ->
                wsFactory.idleTimeout = Duration.ofMinutes(2)
            }

            // Register MIME types and strip charset for binary/module resources.
            // BinaryContentTypeFilter ensures .wasm → application/wasm and .mjs → application/javascript
            // without the charset suffix that Jetty appends and browsers reject.
            config.jetty.modifyServletContextHandler { handler ->
                handler.mimeTypes.addMimeMapping("wasm", "application/wasm")
                handler.mimeTypes.addMimeMapping("mjs", "application/javascript")
                handler.mimeTypes.addMimeMapping("webmanifest", "application/manifest+json")
                handler.addFilter(FilterHolder(BinaryContentTypeFilter()), "/*", EnumSet.of(DispatcherType.REQUEST))
            }

            config.jetty.modifyServer { server ->
                server.connectors.forEach { connector ->
                    if (connector is org.eclipse.jetty.server.ServerConnector) {
                        connector.idleTimeout = Duration.ofMinutes(5).toMillis()
                    }
                }
            }

            // CORS, from config (server.cors.*): an allowed origin gets the headers, another is served without them
            if (corsSettings.allowAll) {
                LOG.info("CORS: any origin, without credentials (server.cors.allowAll=true)")
            } else {
                LOG.info("CORS: allowed origins {}", corsSettings.allowedHosts)
            }
            Cors(corsSettings).configure(config)

            // Serve frontend assets from work/deployment/<subdir> (each subdir at its own context)
            configureFrontendStaticFiles(config)

            config.staticFiles.add { staticFileConfig ->
                staticFileConfig.directory = STATIC_IMAGES_FILES_DIR
                staticFileConfig.location = Location.CLASSPATH
                staticFileConfig.hostedPath = STATIC_HOSTED_IMAGE_PATH
                staticFileConfig.precompressMaxSize = 0
            }

            config.http.defaultContentType = "application/json"
            config.http.maxRequestSize = MAX_REQUEST_SIZE

            configureRoutes(config)
        }
    }

    /**
     * Scans subdirectories under the work directory's `deployment/` and registers each one as an external static file
     * source served at its own context path (`/<dirname>/`). The API routes under each context, so its pages reach the
     * API without cross-origin issues, are registered with the routes, after the remote host's ([configureRoutes]).
     */
    private fun configureFrontendStaticFiles(config: JavalinConfig) {
        val frontendBase = checkNotNull(StoreConfig.deploymentDir) { "Work directory not set" }
        if (!Files.isDirectory(frontendBase)) {
            LOG.info("Deployment directory not found: {} — skipping external static files", frontendBase)
            return
        }

        try {
            Files.list(frontendBase).use { subdirs ->
                subdirs.filter { Files.isDirectory(it) }.forEach { subdir ->
                    val dirPath = subdir.toString()
                    val contextName = subdir.fileName.toString()
                    val contextPrefix = "/$contextName"
                    config.staticFiles.add { staticFileConfig ->
                        staticFileConfig.directory = dirPath
                        staticFileConfig.location = Location.EXTERNAL
                        staticFileConfig.hostedPath = contextPrefix
                        staticFileConfig.precompressMaxSize = 0
                    }
                    deployedContexts += contextName
                    LOG.info("Serving frontend context '{}' from: {} (with API at {}/api/)", contextName, dirPath, contextPrefix)
                }
            }
        } catch (e: IOException) {
            LOG.warn("Failed to scan frontend directory: {}", frontendBase, e)
        }
    }

    /**
     * Sends a path inside a deployed context with a name that starts with a dot (`.env`, `.git/settings.json`) to the
     * context's page, whatever its extension: a hidden file is in the folder by accident, and is not served.
     */
    private fun refuseHiddenFile(ctx: Context) {
        val segments = segmentsOf(ctx.path())
        val context = segments.firstOrNull() ?: return
        if (context !in deployedContexts || segments.drop(1).none { it.startsWith(".") }) return
        ctx.redirect("/$context/index.html")
        ctx.skipRemainingHandlers()
    }

    /**
     * Answers a request for a file of a deployed context with its gzipped copy, `<file>.gz`, when the deploy wrote one
     * and the client takes gzip: `Content-Encoding: gzip`, the file's own type, and `Vary: Accept-Encoding`. Anything
     * else is left to the context's static files.
     */
    private fun servePrecompressed(ctx: Context, contextDir: Path, contextPrefix: String) {
        if (ctx.method() != HandlerType.GET && ctx.method() != HandlerType.HEAD) return
        if (!(ctx.header("Accept-Encoding") ?: "").contains("gzip")) return
        val requested = ctx.path().removePrefix("$contextPrefix/")
        if (requested.isEmpty() || requested.endsWith("/")) return
        val gzipped = contextDir.resolve("$requested.gz").normalize()
        if (!gzipped.startsWith(contextDir) || !Files.isRegularFile(gzipped)) return
        val type = ctx.req().servletContext.getMimeType(requested) ?: "application/octet-stream"
        ctx.res().contentType = type
        // the binary types go with no charset (BinaryContentTypeFilter); the others, text, in UTF-8
        if (type == "application/wasm") ctx.res().characterEncoding = null
        ctx.header("Content-Encoding", "gzip")
        Cors.addVary(ctx, "Accept-Encoding")
        ctx.result(Files.newInputStream(gzipped))
        // answered here: the context's static files, which would send the file itself, are skipped, and so are the
        // handlers after it (this answer is not timed)
        ctx.skipRemainingHandlers()
    }

    private fun configureRoutes(config: JavalinConfig) {
        config.routes.exception(Exception::class.java) { e, ctx ->
            LOG.error("Unhandled exception in request processing", e)
            // the same body the API answers with, so every failure of the server has its code
            JavalinApiRoutes.answerFailure(ctx, ApiException(Api.Error.INTERNAL))
        }

        // a path under /dispatcher/ carries a session's route, and a download's signed address: neither goes to the log
        config.routes.before { ctx ->
            if ("/dispatcher/" !in ctx.path()) LOG.debug("HTTP {} {}", ctx.method(), ctx.path())
        }

        // times every request; /metrics (with management.token) and the health checks
        businessContext.observability.configure(config)
        // the products' images, at the root and under any context: before the deployed contexts' files, whose route
        // would take `/<context>/image/…` first
        ImageController.configure(config)
        WebCacheController.configure(config, StoreConfig.config?.getList("server.webCache.hosts") ?: listOf())

        // Remote host: the id each tab asks for before it opens the socket, the socket, the files of the sessions and
        // the client's page, at the root and under each remote context (deployment/remote.*). Before the API: its
        // session id route is under /api, and the web server takes the first route that matches, where the API answers
        // every path no action has. A page of another site opens a socket only from an origin CORS allows
        remoteHost.configure(config, trustedProxies) { origin ->
            corsSettings.allowAll || Cors.allows(origin, corsSettings.allowedHosts)
        }

        // the actions, the products' images and the document under each deployed context too, so its pages reach them
        // by a relative address: after the remote host's, whose session id route is under each remote context's /api
        for (context in deployedContexts) businessContext.configureApi(config, "/$context")

        // ahead of all that serves a context's files: the gzipped copies, the static files
        config.routes.before { ctx -> refuseHiddenFile(ctx) }

        // a file a deploy gzipped (`<file>.gz`, beside it) goes as it is to a client that takes gzip; any other is the
        // context's static files'
        val frontendBase = checkNotNull(StoreConfig.deploymentDir) { "Work directory not set" }
        for (context in deployedContexts) {
            config.routes.before("/$context/*") { ctx -> servePrecompressed(ctx, frontendBase.resolve(context), "/$context") }
        }

        // the actions and the products' images; an action that reports may be followed as a task
        businessContext.configureApi(config, "")

        // Landing page: lists available frontend contexts
        LandingPageController.configure(config)

        // The mesh between instances (cluster.peers): its route, and the remote view sessions it tells
        businessContext.configureCluster(config, cleanUp)

        // Dev-mode live reload: WebSocket + notify endpoint
        if (devMode) {
            DevReloadController.configure(config, cleanUp)
            DevDbResetController.configure(config)
            DevHeapController.configure(config)
            DevGcController.configure(config)
        }

        val deployment = checkNotNull(StoreConfig.deploymentDir) { "Work directory not set" }

        // SPA fallback: redirect unmatched paths within a frontend context to its index.html.
        // This must be last, after all specific routes are defined.
        config.routes.before { ctx ->
            val path = ctx.path()
            // Exclude API, WebSocket, health, and static resources from SPA redirect
            if (!path.startsWith("/api/")
                && !path.contains("/api/")
                && !path.startsWith("/ws/")
                && !path.startsWith("/health")
                && !path.startsWith("/dispatcher")
                // a session's route under a context: its downloads (`/<context>/dispatcher/<route>/download/<n>`)
                && !path.contains("/dispatcher/")
                && !path.startsWith("/web-cache/")
                && !path.startsWith("/__dev/")
                && path != "/"
                && !isStaticResource(path)
            ) {
                // it runs before the static files: what they hold is theirs to serve, whatever its extension
                if (isDeployedFile(deployment, path)) {
                    // they leave the response's type, the API's JSON by default, on a file whose type they do not know
                    ctx.contentType(ctx.req().servletContext.getMimeType(path) ?: "application/octet-stream")
                    return@before
                }
                // Resolve context-aware SPA fallback: /<context>/anything -> /<context>/index.html
                val secondSlash = path.indexOf('/', 1)
                if (secondSlash > 0) {
                    val contextPath = path.substring(0, secondSlash)
                    LOG.debug("SPA fallback for path: {} -> {}/index.html", path, contextPath)
                    ctx.redirect("$contextPath/index.html")
                }
            }
        }
    }

    /**
     * Starts the HTTP server. What it starts is pushed on the server's clean-up as it goes, so a start that fails is
     * undone by [stop], which the shutdown hook runs.
     */
    fun start() {
        try {
            businessContext.configure(cleanUp)
            val app = createJavalinApp()
            this.app = app
            cleanUp.push { app.stop() }

            businessContext.start(cleanUp)

            app.start(port)
            LOG.info("Javalin server started on port {}", port)
            businessContext.startCluster()
        } catch (e: Exception) {
            LOG.error("Failed to start Javalin server", e)
            throw AssertionError("Server startup failed", e)
        }
    }

    /**
     * Stops the HTTP server and cleans up resources gracefully: what was started stops in the reverse order, the
     * remote views' work and then the HTTP server first, so no request is being answered when what answers it (the
     * database, the sessions, the mesh) goes away; and each part stops whatever happened to the one before it.
     */
    fun stop() {
        try {
            cleanUp.run()
            LOG.info("Javalin server stopped")
        } catch (e: Exception) {
            LOG.error("Error stopping server", e)
        }
    }
}

