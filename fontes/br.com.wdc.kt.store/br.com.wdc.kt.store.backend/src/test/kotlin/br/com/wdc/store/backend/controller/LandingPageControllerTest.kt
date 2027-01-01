package br.com.wdc.store.backend.controller

import br.com.wdc.store.domain.StoreConfig
import io.javalin.Javalin
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The landing page lists what is deployed, each context with the description it gives in its `context.html`, in the
 * language the request asks first.
 */
class LandingPageControllerTest {

    private lateinit var workDir: Path
    private lateinit var javalin: Javalin

    @BeforeTest
    fun setUp() {
        workDir = Files.createTempDirectory("landing-page")
        Files.writeString(Files.createDirectories(workDir.resolve("config")).resolve("application.toml"), "")
        val deployment = workDir.resolve("deployment")
        Files.writeString(
            Files.createDirectories(deployment.resolve("remote.react.kotlin")).resolve("context.html"),
            "<p><strong>React · Kotlin</strong> — a remote view.</p>\n",
        )
        Files.createDirectories(deployment.resolve("compose"))
        StoreConfig.Internals.load(workDir)
        javalin = Javalin.create { config -> LandingPageController.configure(config) }.start("127.0.0.1", 0)
    }

    @AfterTest
    fun tearDown() {
        if (::javalin.isInitialized) javalin.stop()
        workDir.toFile().deleteRecursively()
    }

    private fun get(path: String, acceptLanguage: String? = null): HttpResponse<String> = HttpClient.newHttpClient().use {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:${javalin.port()}$path"))
        if (acceptLanguage != null) request.header("Accept-Language", acceptLanguage)
        it.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun everyDeployedContext_hasItsCard_inOrder_withItsOwnDescription() {
        for (path in listOf("/", "/index.html")) {
            val page = get(path)
            assertEquals(200, page.statusCode(), path)
            assertEquals("text/html;charset=utf-8", page.headers().firstValue("Content-Type").orElse("").lowercase().replace(" ", ""))
            val html = page.body()
            assertContains(html, "<html lang=\"en-US\">")
            assertContains(html, "<h1>WeDoCode — Experimental Frontends</h1>")
            val compose = html.indexOf("""<h2><a href="/compose/index.html">compose</a></h2>""")
            val remote = html.indexOf("""<h2><a href="/remote.react.kotlin/index.html">remote.react.kotlin</a></h2>""")
            assertTrue(compose in 0..<remote, "sorted: $html")
            assertContains(html, """<div class="description"><em>No description available.</em></div>""")
            assertContains(html, """<div class="description"><p><strong>React · Kotlin</strong> — a remote view.</p></div>""")
            assertContains(html, "--store-color-primary:", message = "the design tokens")
        }
    }

    @Test
    fun theTexts_areInTheLanguageTheRequestAsksFirst() {
        val html = get("/", acceptLanguage = "pt-BR,pt;q=0.9,en;q=0.8").body()
        assertContains(html, "<html lang=\"pt-BR\">")
        assertContains(html, "<h1>WeDoCode — Frontends experimentais</h1>")
        assertContains(html, "<em>Sem descrição.</em>")

        assertContains(get("/", acceptLanguage = "fr-FR").body(), "<html lang=\"en-US\">", message = "a language not in the catalog")
    }

    @Test
    fun withNoDeploymentFolder_thePageSaysSo() {
        workDir.resolve("deployment").toFile().deleteRecursively()
        assertContains(get("/").body(), """<p class="no-contexts">No frontend context available.</p>""")
    }

    @Test
    fun theFirstLanguage_isTheHeadersFirstTag() {
        assertEquals("pt-BR", LandingPageController.firstLanguage("pt-BR,pt;q=0.9,en;q=0.8"))
        assertEquals("en", LandingPageController.firstLanguage(" en ;q=1"))
        assertNull(LandingPageController.firstLanguage(null))
        assertNull(LandingPageController.firstLanguage(" "))
    }
}
