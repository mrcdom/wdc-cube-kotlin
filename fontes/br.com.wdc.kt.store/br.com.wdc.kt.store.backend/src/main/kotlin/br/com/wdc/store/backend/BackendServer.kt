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
import br.com.wdc.store.backend.controller.WebCacheController
import br.com.wdc.store.view.remote.RemoteHostBootstrap
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import io.javalin.Javalin
import io.javalin.config.JavalinConfig
import io.javalin.http.staticfiles.Location
import io.javalin.json.JsonMapper
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.lang.reflect.Type
import java.nio.file.Files
import java.nio.file.Paths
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
    private val cors: CorsSettings = CorsSettings.DEFAULT,
) {

    /**
     * The CORS policy (`server.cors.*`). With [allowAll], any origin may read the answers (`*`, for development), and
     * none with credentials: a page of any site could otherwise act as the user, so the two together stop the start.
     * Otherwise only [allowedHosts] get the CORS headers.
     */
    data class CorsSettings(val allowAll: Boolean, val allowedHosts: List<String>, val allowCredentials: Boolean) {
        init {
            require(!(allowAll && allowCredentials)) {
                "server.cors.allowAll does not combine with server.cors.allowCredentials: any site's page could act as the user"
            }
            // refused here, naming the key, before the server says which origins it allows
            for (host in allowedHosts) {
                Cors.refusalOf(host)?.let { throw IllegalArgumentException("server.cors.allowedHosts: $it") }
            }
        }

        companion object {
            /** A desktop shell's three origins and the local development hosts. */
            val DEFAULT_ALLOWED_HOSTS = listOf(
                "tauri://localhost", "https://tauri.localhost", "http://tauri.localhost",
                "http://localhost:8080", "http://store-wdc.localhost:8080",
            )

            val DEFAULT = CorsSettings(allowAll = false, allowedHosts = DEFAULT_ALLOWED_HOSTS, allowCredentials = true)

            /** Reads `server.cors.allowAll`, `allowedHosts` (the defaults when none) and `allowCredentials`. */
            fun of(config: AppConfig): CorsSettings {
                val allowAll = config.getBoolean("server.cors.allowAll", false)
                val hosts = config.getList("server.cors.allowedHosts").ifEmpty { DEFAULT_ALLOWED_HOSTS }
                return CorsSettings(allowAll, hosts, config.getBoolean("server.cors.allowCredentials", !allowAll))
            }
        }
    }

    companion object {
        private var LOG = Log.getLogger("BackendServer")

        /**
         * The largest request body: the largest image in Base64 (four bytes for every three), with room for the rest of
         * the JSON. A larger one is a 413. The proxy in front takes as much (`client_max_body_size` in the compose
         * setup's nginx.conf).
         */
        internal const val MAX_REQUEST_SIZE: Long = ProductImageUpdate.MAX_IMAGE * 4L / 3 + 64 * 1024

        private const val STATIC_FILES_DIR = "META-INF/resources"
        private const val STATIC_IMAGES_FILES_DIR = "$STATIC_FILES_DIR/images"
        private const val STATIC_FILES_EXTERNAL_DIR_ENV = "STORE_STATIC_FILES_DIR"
        private const val STATIC_FILES_EXTERNAL_DIR_PROPERTY = "store.staticFilesDir"
        private const val STATIC_HOSTED_IMAGE_PATH = "/images"

        private const val DEFAULT_PORT = 8080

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

        private fun resolveStaticFilesSettings(): StaticFilesSettings {
            var customStaticDir = System.getProperty(STATIC_FILES_EXTERNAL_DIR_PROPERTY)
            if (customStaticDir.isNullOrBlank()) {
                customStaticDir = System.getenv(STATIC_FILES_EXTERNAL_DIR_ENV)
            }

            if (!customStaticDir.isNullOrBlank()) {
                val resolvedPath = Paths.get(customStaticDir).toAbsolutePath().normalize()
                if (Files.isDirectory(resolvedPath)) {
                    return StaticFilesSettings(resolvedPath.toString(), Location.EXTERNAL)
                }
                LOG.warn("External static files directory does not exist: {} (resolved to {}). Falling back to classpath.", customStaticDir, resolvedPath)
            }

            return StaticFilesSettings(STATIC_FILES_DIR, Location.CLASSPATH)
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
            val cors = CorsSettings.of(config)
            val server = BackendServer(port, devMode, cors)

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

    private data class StaticFilesSettings(val directory: String, val location: Location)

    private val cleanUp = Defer()

    /** The remote views' host of this server. */
    private val remoteHost = RemoteHostBootstrap()
    private val businessContext = BusinessContext(remoteHost)

    /**
     * The proxies in front whose `X-Real-IP` names the client (`server.trustedProxies`: addresses and CIDR ranges),
     * for the REST and the remote views alike; none by default, and then the connection's address is the client's.
     */
    private val trustedProxies = TrustedProxies(StoreConfig.config?.getList("server.trustedProxies") ?: listOf())
    private val staticFilesSettings = resolveStaticFilesSettings()
    private val deployedContexts: List<String> = detectDeployedContexts()
    private var app: Javalin? = null

    /** The directory of the deployed frontends: `deployment/` under the work directory. */
    private fun deploymentDir(): File =
        StoreConfig.deploymentDir?.toFile() ?: throw IllegalStateException("Work directory not set")

    /**
     * Scans the deployment directory for subdirectories, each representing a deployed frontend
     * context (e.g. "native" for React/JS, "compose" for Wasm/Compose).
     */
    private fun detectDeployedContexts(): List<String> {
        val deploymentDir = deploymentDir()
        if (!deploymentDir.isDirectory) return emptyList()

        return deploymentDir.listFiles()
            ?.filter { it.isDirectory && File(it, "index.html").exists() }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()
    }

    /**
     * The browser clients there to open: the remote React client's bundle (built into the static files) and the
     * deployed contexts.
     */
    private fun availableClients(): Set<String> {
        val reactBundle = when (staticFilesSettings.location) {
            Location.EXTERNAL -> File(staticFilesSettings.directory, "index.html").exists()
            else -> javaClass.classLoader.getResource("${staticFilesSettings.directory}/index.html") != null
        }
        val contexts = deployedContexts.toSet()
        return LandingPage.CLIENTS.filter { if (it == "remote-react") reactBundle else it in contexts }.toSet()
    }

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

            config.jetty.modifyServer { server ->
                server.connectors.forEach { connector ->
                    if (connector is org.eclipse.jetty.server.ServerConnector) {
                        connector.idleTimeout = Duration.ofMinutes(5).toMillis()
                    }
                }
            }

            // the backend's own pages pass whatever their host and port (Cors skips same-origin requests); these are
            // the other origins allowed to call it
            if (cors.allowAll) {
                LOG.info("CORS: any origin, without credentials (server.cors.allowAll=true)")
            } else {
                LOG.info("CORS: allowed origins {}", cors.allowedHosts)
            }
            Cors.install(config) {
                // an action's answer says what the server took: unless exposed, a page on another origin cannot read it
                exposedHeaders += Api.SERVER_TIMING_HEADER
                maxAge = 600
                if (cors.allowAll) {
                    anyOrigin()
                } else {
                    allowOrigins(*cors.allowedHosts.toTypedArray())
                    allowCredentials = cors.allowCredentials
                }
            }

            config.staticFiles.add { staticFileConfig ->
                staticFileConfig.directory = staticFilesSettings.directory
                staticFileConfig.location = staticFilesSettings.location
                staticFileConfig.precompressMaxSize = 0
            }

            config.staticFiles.add { staticFileConfig ->
                staticFileConfig.directory = STATIC_IMAGES_FILES_DIR
                staticFileConfig.location = Location.CLASSPATH
                staticFileConfig.hostedPath = STATIC_HOSTED_IMAGE_PATH
                staticFileConfig.precompressMaxSize = 0
            }

            // Deployed frontends: registered as explicit routes in configureRoutes()
            for (context in deployedContexts) {
                val contextDir = File(deploymentDir(), context).absolutePath
                LOG.info("Deployed frontend registered: /{} -> {}", context, contextDir)
            }

            config.http.defaultContentType = "application/json"
            config.http.maxRequestSize = MAX_REQUEST_SIZE

            configureRoutes(config)
        }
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
        // the client's page, at the root and under each remote context (deployment/remote.*). Before the API: its session id route is
        // under /api, and the web server takes the first route that matches, where the API answers every path no action
        // has; and before the deployed contexts' files, whose route would take `/<context>/api/session/init` first. A
        // page of another site opens a socket only from an origin CORS allows
        remoteHost.configure(config, trustedProxies) { origin -> cors.allowAll || Cors.allows(origin, cors.allowedHosts) }

        // the actions, the products' images and the document under each deployed context too, so its pages reach them
        // by a relative address: before the context's files, whose route would take theirs
        for (context in deployedContexts) businessContext.configureApi(config, "/$context")

        // Serve deployed frontend files with correct MIME types and optional gzip pre-compression
        for (context in deployedContexts) {
            val contextBaseDir = File(deploymentDir(), context).canonicalFile
            config.routes.get("/$context/<path>") { ctx ->
                val requestedPath = ctx.pathParam("path")
                val file = deployedFile(
                    contextBaseDir = contextBaseDir,
                    requestedPath = requestedPath,
                )
                if (file == null) {
                    ctx.status(404)
                    return@get
                }
                val contentType = when {
                    requestedPath.endsWith(".js") || requestedPath.endsWith(".mjs") -> "application/javascript"
                    requestedPath.endsWith(".css") -> "text/css"
                    requestedPath.endsWith(".wasm") -> "application/wasm"
                    requestedPath.endsWith(".html") -> "text/html; charset=utf-8"
                    requestedPath.endsWith(".json") -> "application/json"
                    requestedPath.endsWith(".png") -> "image/png"
                    requestedPath.endsWith(".jpg") || requestedPath.endsWith(".jpeg") -> "image/jpeg"
                    requestedPath.endsWith(".gif") -> "image/gif"
                    requestedPath.endsWith(".svg") -> "image/svg+xml"
                    requestedPath.endsWith(".ico") -> "image/x-icon"
                    requestedPath.endsWith(".map") -> "application/json"
                    requestedPath.endsWith(".txt") -> "text/plain"
                    requestedPath.endsWith(".woff") -> "font/woff"
                    requestedPath.endsWith(".woff2") -> "font/woff2"
                    requestedPath.endsWith(".ttf") -> "font/ttf"
                    else -> "application/octet-stream"
                }
                // Use servlet API directly to prevent Javalin/Jetty from appending ;charset=utf-8
                // (WebAssembly.compileStreaming requires exactly "application/wasm" without parameters)
                ctx.res().setContentType(contentType)
                ctx.res().characterEncoding = null
                val acceptEncoding = ctx.header("Accept-Encoding") ?: ""
                if (acceptEncoding.contains("gzip")) {
                    val gzFile = File(contextBaseDir, "$requestedPath.gz")
                    if (gzFile.isFile) {
                        ctx.header("Content-Encoding", "gzip")
                        Cors.addVary(ctx, "Accept-Encoding")
                        ctx.result(gzFile.inputStream())
                        LOG.debug("Serving pre-compressed: /{}/{}", context, requestedPath)
                        return@get
                    }
                }
                ctx.result(file.inputStream())
            }
        }

        // the actions and the products' images; an action that reports may be followed as a task
        businessContext.configureApi(config, "")

        // the landing page: what the demo is, and which client to open
        val landing = LandingPage(availableClients())
        config.routes.get("/") { ctx -> ctx.html(landing.html) }

        // Deployed frontend context routes: /{context} and /{context}/ → /{context}/index.html
        for (context in deployedContexts) {
            config.routes.get("/$context") { ctx -> ctx.redirect("/$context/index.html") }
            config.routes.get("/$context/") { ctx -> ctx.redirect("/$context/index.html") }
        }

        // The mesh between instances (cluster.peers): its route, and the remote view sessions it tells
        businessContext.configureCluster(config, cleanUp)

        // Dev-mode live reload: WebSocket + notify endpoint
        if (devMode) {
            DevReloadController.configure(config, cleanUp)
            DevDbResetController.configure(config)
            DevHeapController.configure(config)
            DevGcController.configure(config)
        }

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
            LOG.info("Static files served from {}: {}", staticFilesSettings.location, staticFilesSettings.directory)
            if (deployedContexts.isNotEmpty()) {
                LOG.info("Deployed frontends: {}", deployedContexts.joinToString(", ") { "/$it/" })
            }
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

/**
 * The file a request for [requestedPath] under a deployed context names, or `null` when there is none: no such file,
 * or a path that leaves the context's directory. Compared path by path, not as text: `native-old/secret.txt` is not
 * inside `native`, though its name starts the same.
 */
internal fun deployedFile(contextBaseDir: File, requestedPath: String): File? {
    val file = File(contextBaseDir, requestedPath).canonicalFile
    return file.takeIf { it.toPath().startsWith(contextBaseDir.canonicalFile.toPath()) && it.isFile }
}
