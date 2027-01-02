package br.com.wdc.store.backend

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.store.domain.StoreConfig
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The whole backend, serving a deployed context's files from `deployment/<context>`: its page at the context's path,
 * a `.wasm` with its own type and no charset, and the gzipped copy a deploy wrote to a client that takes gzip.
 */
class DeployedFilesTest {

    private lateinit var workDir: Path
    private lateinit var server: BackendServer
    private var port = 0

    private val wasm = byteArrayOf(0, 0x61, 0x73, 0x6d, 1, 0, 0, 0)
    private val gzippedWasm = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(wasm) } }.toByteArray()

    @BeforeTest
    fun setUp() {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
        workDir = Files.createTempDirectory("deployed-files")
        val config = Files.createDirectories(workDir.resolve("config"))
        Files.writeString(
            config.resolve("application.toml"),
            """
            [database]
            url = "jdbc:h2:mem:deployed-files;DB_CLOSE_DELAY=-1"

            [security]
            jwt.secret = "deployed-files-test-secret-of-forty-bytes"
            """.trimIndent(),
        )
        // a client as compose.web's deploy.sh leaves it: its page, its module and the module's gzipped copy
        val context = Files.createDirectories(workDir.resolve("deployment").resolve("compose"))
        Files.writeString(context.resolve("index.html"), "<!doctype html><title>compose</title>")
        Files.write(context.resolve("app.wasm"), wasm)
        Files.write(context.resolve("app.wasm.gz"), gzippedWasm)
        Files.writeString(context.resolve("app.js"), "console.log('app')")
        port = ServerSocket(0).use { it.localPort }
        // the real path: the static files refuse one reached through a link (the temporary folder, on macOS)
        StoreConfig.Internals.load(workDir.toRealPath())
        server = BackendServer(port)
        server.start()
    }

    @AfterTest
    fun tearDown() {
        if (::server.isInitialized) server.stop()
        workDir.toFile().deleteRecursively()
    }

    private fun get(path: String, vararg headers: String): HttpResponse<ByteArray> = HttpClient.newHttpClient().use { http ->
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
        if (headers.isNotEmpty()) request.headers(*headers)
        http.send(request.GET().build(), HttpResponse.BodyHandlers.ofByteArray())
    }

    @Test
    fun theContextsPage_isAnsweredAtItsPathAndItsIndex_andWithTheSlashIsRedirectedToItsIndex() {
        // the static files answer the context's path and its index.html with the page
        for (path in listOf("/compose", "/compose/index.html")) {
            val answer = get(path)
            assertEquals(200, answer.statusCode(), path)
            assertEquals("<!doctype html><title>compose</title>", String(answer.body()), path)
        }
        // the single-page fallback, before the static files, sends the path with the slash to the page
        val slash = get("/compose/")
        assertEquals(302, slash.statusCode())
        assertEquals("/compose/index.html", slash.headers().firstValue("Location").orElse(null))
    }

    @Test
    fun aDeployedFile_isServedWhateverItsExtension_andAPathThatIsNoFileGoesToThePage() {
        val context = workDir.resolve("deployment").resolve("compose")
        val deployed = listOf("app.js.LICENSE.txt", "favicon.ico", "photo.webp", "photo.jpeg", "app.webmanifest", "no-extension", "img/a b.avif", "a+b.txt", "100%.txt")
        for (name in deployed) {
            val file = context.resolve(name)
            Files.createDirectories(file.parent)
            Files.writeString(file, "content of $name")
            val answer = get("/compose/" + name.replace("%", "%25").replace(" ", "%20"))
            assertEquals(200, answer.statusCode(), name)
            assertEquals("content of $name", String(answer.body()), name)
        }
        // no file there: an address of the client's, or a folder, goes to its page
        for (path in listOf("/compose/none.txt", "/compose/some/place", "/compose/img", "/compose/bad%5C..%5Cname")) {
            val answer = get(path)
            assertEquals(302, answer.statusCode(), path)
            assertEquals("/compose/index.html", answer.headers().firstValue("Location").orElse(null), path)
        }
        // nor is a path whose slash, percent sign or dots are encoded, or that has an empty segment, a file's
        for (path in listOf("/compose/some%2Fplace", "/compose/img%2Fa%20b.avif", "/compose/a%25b", "/compose/a//b",
            "/compose/%252e%252e/x", "/compose/..%2f..%2fconfig%2fapplication.toml")) {
            val answer = get(path)
            assertEquals(302, answer.statusCode(), path)
            assertEquals("/compose/index.html", answer.headers().firstValue("Location").orElse(null), path)
        }
        assertEquals(404, get("/a%2Fb").statusCode(), "outside a context there is no page")
        // a missing file of a page's own kind says so, instead of answering with the page
        assertEquals(404, get("/compose/none.js").statusCode())
    }

    @Test
    fun aDeployedFile_hasItsOwnType_andNoneTheServerKnowsIsBytes() {
        val context = workDir.resolve("deployment").resolve("compose")
        val types = mapOf(
            "app.webmanifest" to "application/manifest+json",
            "notices.txt" to "text/plain",
            "LICENSE" to "application/octet-stream",
            "data.unknown" to "application/octet-stream",
        )
        for ((name, type) in types) {
            Files.writeString(context.resolve(name), "content of $name")
            val answer = get("/compose/$name")
            assertEquals(200, answer.statusCode(), name)
            assertEquals(type, answer.headers().firstValue("Content-Type").orElse("").substringBefore(';'), name)
        }
    }

    @Test
    fun aHiddenFile_leftInTheFolder_isNotServed_whateverItsExtension() {
        val context = workDir.resolve("deployment").resolve("compose")
        val hidden = listOf(
            ".env", ".keys.json", ".git/config", ".git/settings.json", ".git/api/data.json", ".git/dispatcher/data.json",
            "api/.keys.json", "dispatcher/.keys.json",
        )
        for (name in hidden) {
            val file = context.resolve(name)
            Files.createDirectories(file.parent)
            Files.writeString(file, "secret")
        }
        // and the copy a deploy gzips beside each file, which is answered on its own
        Files.write(context.resolve(".keys.json.gz"), gzippedWasm)
        val encoded = listOf("%2Eenv", "%2Ekeys.json", "%2Egit/settings.json")
        for (path in (hidden + encoded).map { "/compose/$it" }) {
            for (headers in listOf(emptyArray(), arrayOf("Accept-Encoding", "gzip"))) {
                val answer = get(path, *headers)
                assertEquals(302, answer.statusCode(), path)
                assertEquals("/compose/index.html", answer.headers().firstValue("Location").orElse(null), path)
            }
        }
        // no other spelling of the address opens a way to one, nor to its gzipped copy
        val spellings = listOf("/%63ompose/", "//compose/", "/compose//", "/compose;a=b/", "/;a/compose/", "/x/../compose/", "/./compose/")
        for (path in spellings.flatMap { start -> hidden.map { start + it } }) {
            assertNotEquals(200, get(path).statusCode(), path)
            assertNotEquals(200, get(path, "Accept-Encoding", "gzip").statusCode(), "$path, gzipped")
        }
    }

    @Test
    fun aWasm_isApplicationWasm_withNoCharset() {
        val answer = get("/compose/app.wasm")
        assertEquals(200, answer.statusCode())
        assertEquals("application/wasm", answer.headers().firstValue("Content-Type").orElse(null))
        assertContentEquals(wasm, answer.body())
    }

    @Test
    fun aClientThatTakesGzip_getsTheCopyTheDeployGzipped_withTheFilesType() {
        val answer = get("/compose/app.wasm", "Accept-Encoding", "gzip")
        assertEquals(200, answer.statusCode())
        assertEquals("gzip", answer.headers().firstValue("Content-Encoding").orElse(null))
        assertEquals("application/wasm", answer.headers().firstValue("Content-Type").orElse(null))
        assertTrue(answer.headers().allValues("Vary").joinToString().contains("Accept-Encoding"), "${answer.headers().map()}")
        assertContentEquals(gzippedWasm, answer.body())

        // a file with no gzipped copy goes as it is
        val script = get("/compose/app.js", "Accept-Encoding", "gzip")
        assertEquals(200, script.statusCode())
        assertEquals(null, script.headers().firstValue("Content-Encoding").orElse(null))
        assertEquals("console.log('app')", String(script.body()))
    }
}
