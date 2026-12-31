package br.com.wdc.store.backend

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.log.Slf4jLogFactory
import br.com.wdc.framework.commons.net.TrustedProxies
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.remote.javalin.DispatcherController
import br.com.wdc.framework.cube.remote.javalin.DownloadController
import br.com.wdc.framework.cube.remote.javalin.IndexHtmlController
import br.com.wdc.framework.cube.remote.javalin.SessionInitController
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.rest.ClientAddress
import br.com.wdc.framework.rest.Cors
import br.com.wdc.framework.rest.JavalinApiRoutes
import br.com.wdc.store.backend.supports.LoggingSupport
import br.com.wdc.framework.domain.config.WorkDir
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.framework.domain.config.AppConfig
import br.com.wdc.store.api.rest.StoreApiRoutes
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

class JavalinApplication(
    config: AppConfig,
    private val port: Int = DEFAULT_PORT,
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
        private val LOG: Log

        private const val STATIC_FILES_DIR = "META-INF/resources"
        private const val STATIC_IMAGES_FILES_DIR = "$STATIC_FILES_DIR/images"
        private const val STATIC_FILES_EXTERNAL_DIR_ENV = "STORE_STATIC_FILES_DIR"
        private const val STATIC_FILES_EXTERNAL_DIR_PROPERTY = "store.staticFilesDir"
        private const val STATIC_HOSTED_IMAGE_PATH = "/images"

        /** The deployment context of the remote view's Kotlin client (`remote.react.kotlin`). */
        private const val REMOTE_KOTLIN_CONTEXT = "remote-kotlin"

        private const val DEFAULT_PORT = 8080

        init {
            Log.setFactory(Slf4jLogFactory())
            LOG = Log.getLogger("JavalinApplication")
        }

        private fun isStaticResource(path: String): Boolean {
            return path.endsWith(".js") ||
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
            try {
                doMain(args)
            } catch (t: Throwable) {
                t.printStackTrace(System.err)
                System.exit(1)
            }
        }

        fun doMain(args: Array<String>) {
            Log.setFactory(Slf4jLogFactory())
            JsonOutputFactory.installCommon()
            JsonInputFactory.installCommon()

            // The work directory is mandatory: the configuration, the log and the runtime folders come from it.
            val workDir = try {
                StoreConfig.resolveWorkDir(args, System.getenv())
            } catch (e: IllegalStateException) {
                System.err.println(e.message)
                exitProcess(2)
            }
            val folders = WorkDir.at(workDir)
            val logging = LoggingSupport.configure(folders.configDir, folders.logDir)
            LOG.info(
                "Logging configured from {}",
                logging ?: "the built-in configuration, to the console: there is no config/${LoggingSupport.CONFIG_FILE_NAME}",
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

            val cors = CorsSettings.of(config)
            if (cors.allowAll) {
                LOG.info("CORS: any origin, without credentials (server.cors.allowAll = true)")
            } else {
                LOG.info("CORS: allowed origins {}", cors.allowedHosts)
            }

            val server = JavalinApplication(config, port, cors)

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

    private val businessContext = BusinessContext(config)

    /**
     * The proxies in front whose `X-Real-IP` names the client (`server.trustedProxies`: addresses and CIDR ranges),
     * for the REST and the remote view alike; none by default, and then the connection's address is the client's.
     */
    private val trustedProxies = TrustedProxies(config.getList("server.trustedProxies"))

    /**
     * Whether a remote view's socket must come over TLS (`server.requireTls`, off by default): its own, or a trusted
     * proxy's that ended it (`X-Forwarded-Proto: https`); a client on this machine may always come. A host in
     * production turns it on.
     */
    private val requireTls = config.getBoolean("server.requireTls", false)
    private val staticFilesSettings = resolveStaticFilesSettings()
    private val deployedContexts: List<String>
    private val app: Javalin

    init {
        businessContext.start()
        deployedContexts = detectDeployedContexts()
        app = createJavalinApp()
    }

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

        // the id each tab asks for before it opens the socket, at the root and under the Kotlin client's context:
        // before the deployed contexts' files, whose route would take `/<context>/api/session/init` first
        SessionInitController.configure(
            config, businessContext.remoteApps, REMOTE_KOTLIN_CONTEXT, trustedProxies = trustedProxies,
        )

        // the actions, the products' images and the document under each deployed context too, so its pages reach them
        // by a relative address: after the session's id, whose route the API's own answer for an unknown path under
        // /<context>/api would take, and before the context's files, whose route would take theirs
        for (context in deployedContexts) StoreApiRoutes.configure(config, context, tasks = businessContext.apiTasks)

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

        // times every request; /metrics (with management.token) and the health checks
        businessContext.observability.configure(config)

        // the actions and the products' images; an action that reports may be followed as a task
        StoreApiRoutes.configure(config, tasks = businessContext.apiTasks)

        // the landing page: what the demo is, and which client to open
        val landing = LandingPage(availableClients())
        config.routes.get("/") { ctx -> ctx.html(landing.html) }

        // Deployed frontend context routes: /{context} and /{context}/ → /{context}/index.html
        for (context in deployedContexts) {
            config.routes.get("/$context") { ctx -> ctx.redirect("/$context/index.html") }
            config.routes.get("/$context/") { ctx -> ctx.redirect("/$context/index.html") }
        }

        // the remote clients' socket, at the root and under the Kotlin client's context: a page of another site opens
        // one only from an origin CORS allows
        DispatcherController.configure(
            config,
            businessContext.remoteApps,
            REMOTE_KOTLIN_CONTEXT,
            trustedProxies = trustedProxies,
            allowedOrigins = { origin -> cors.allowAll || Cors.allows(origin, cors.allowedHosts) },
            requireTls = requireTls,
        )
        // the files the sessions offer their clients, by the signed addresses they wrote
        DownloadController.configure(config, businessContext.remoteApps, REMOTE_KOTLIN_CONTEXT)
        // the other instances' connections, with cluster.peers
        businessContext.cluster?.mesh?.configure(config)
        // the TypeScript client at the root, the Kotlin one under its context
        IndexHtmlController.configure(config, REMOTE_KOTLIN_CONTEXT)

        config.routes.before { ctx ->
            val path = ctx.path()
            if (!path.startsWith("/api/")
                && !path.startsWith("/health")
                && path != "/metrics"
                && !path.startsWith("/dispatcher")
                && !path.startsWith("/$REMOTE_KOTLIN_CONTEXT/dispatcher")
                && path != "/$REMOTE_KOTLIN_CONTEXT${SessionInitController.PATH}"
                && path != "/index.html"
                && path != "/"
                && !isStaticResource(path)
                && deployedContexts.none { path.startsWith("/$it/") || path == "/$it" }
            ) {
                LOG.debug("Unknown path, to the landing page: {}", path)
                ctx.redirect("/")
            }
        }
    }

    fun start() {
        try {
            businessContext.startRemoteViews()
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
     * The HTTP server stops first, so no request is being answered when what answers it (the database, the
     * sessions, the mesh) goes away; and each part stops whatever happened to the one before it.
     */
    fun stop() {
        stopEach(
            "remote views" to { businessContext.stopRemoteViews() },
            "HTTP server" to {
                app.stop()
                LOG.info("Javalin server stopped")
            },
            "business context" to { businessContext.stop() },
        )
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

/** Runs every step, in order, each one whatever happened to the ones before it; a failure is logged. */
internal fun stopEach(vararg steps: Pair<String, () -> Unit>) {
    for ((name, stop) in steps) {
        try {
            stop()
        } catch (e: Exception) {
            STOP_LOG.error("Error stopping the {}", name, e)
        }
    }
}

private val STOP_LOG by lazy { org.slf4j.LoggerFactory.getLogger("JavalinApplication") }
