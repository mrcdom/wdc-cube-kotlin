package br.com.wdc.store.backend.controller

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.i18n.MessageKeys
import br.com.wdc.store.i18n.Messages
import io.javalin.config.JavalinConfig
import io.javalin.http.Context
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Generates a dynamic landing page listing all available frontend contexts found under the work directory's
 * `deployment/`. Each context's description is loaded from `deployment/<context>/context.html`. Its texts come from
 * the catalog, in the language of the request's `Accept-Language`; its colors and sizes from the design tokens
 * (`landing/tokens.css`, generated from them).
 */
class LandingPageController {

    companion object {
        private val LOG = Log.getLogger("LandingPageController")

        /** The design tokens' CSS variables, generated from tokens.json. */
        private val CSS_VARIABLES: String by lazy {
            (LandingPageController::class.java.getResource("/landing/tokens.css")?.readText()
                ?: error("landing/tokens.css is missing from the backend's resources")).trimEnd()
        }

        fun configure(config: JavalinConfig) {
            val controller = LandingPageController()
            config.routes.get("/", controller::handle)
            config.routes.get("/index.html", controller::handle)
        }

        /** The first language of an `Accept-Language` header (`pt-BR,pt;q=0.9,en;q=0.8` → `pt-BR`). */
        internal fun firstLanguage(acceptLanguage: String?): String? {
            if (acceptLanguage.isNullOrBlank()) return null
            val first = acceptLanguage.split(",")[0]
            return first.split(";")[0].trim()
        }

        private fun text(messages: Messages, key: String): String = escapeHtml(messages.text(key))

        private fun escapeHtml(text: String): String = text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    private fun handle(ctx: Context) {
        val frontendBase = checkNotNull(StoreConfig.deploymentDir) { "Work directory not set" }
        val messages = Messages.of(firstLanguage(ctx.header("Accept-Language")))
        val language = messages.language.tag
        val html = StringBuilder()

        html.append(
            """
            <!DOCTYPE html>
            <html lang="$language">
            <head>
                <meta charset="UTF-8">
                <meta name="viewport" content="width=device-width, initial-scale=1.0">
                <title>${text(messages, MessageKeys.LandingTitle)}</title>
                <style>
            {{design-tokens}}
                    * { margin: 0; padding: 0; box-sizing: border-box; }
                    body {
                        font-family: var(--store-font-family-base);
                        background: var(--store-color-background);
                        color: var(--store-color-on-surface);
                        padding: 2rem;
                        max-width: 900px;
                        margin: 0 auto;
                    }
                    h1 { font-size: var(--store-font-size-display); margin-bottom: var(--store-spacing-xs); }
                    .intro {
                        background: var(--store-color-surface);
                        border-left: 4px solid var(--store-color-primary);
                        padding: var(--store-spacing-md) var(--store-spacing-xl);
                        margin-bottom: var(--store-spacing-xxl);
                        border-radius: var(--store-radius-sm);
                        box-shadow: 0 1px 3px rgba(0,0,0,0.08);
                    }
                    .intro p { line-height: 1.6; color: var(--store-color-on-surface-variant); }
                    .contexts { display: grid; gap: var(--store-spacing-md); }
                    .context-card {
                        background: var(--store-color-surface);
                        border-radius: var(--store-radius-md);
                        padding: var(--store-spacing-xl);
                        box-shadow: 0 2px 6px rgba(0,0,0,0.06);
                        border: 1px solid var(--store-color-outline-variant);
                        transition: box-shadow 0.2s, border-color 0.2s;
                    }
                    .context-card:hover {
                        box-shadow: 0 4px 12px rgba(0,0,0,0.12);
                        border-color: var(--store-color-primary);
                    }
                    .context-card h2 { font-size: var(--store-font-size-title); margin-bottom: var(--store-spacing-xs); }
                    .context-card h2 a {
                        color: var(--store-color-primary);
                        text-decoration: none;
                    }
                    .context-card h2 a:hover { text-decoration: underline; }
                    .context-card .description { color: var(--store-color-on-surface-variant); line-height: 1.5; }
                    .no-contexts { color: var(--store-color-on-surface-variant); font-style: italic; }
                </style>
            </head>
            <body>
                <h1>${text(messages, MessageKeys.LandingTitle)}</h1>
                <div class="intro">
                    <p>${text(messages, MessageKeys.LandingIntro)}</p>
                </div>
                <div class="contexts">

            """.trimIndent().replace("{{design-tokens}}", CSS_VARIABLES),
        )

        if (!frontendBase.isDirectory()) {
            html.append("<p class=\"no-contexts\">").append(text(messages, MessageKeys.LandingNoContexts)).append("</p>")
        } else {
            try {
                Files.list(frontendBase).use { subdirs ->
                    subdirs.filter { it.isDirectory() }.sorted().forEach { subdir ->
                        val contextName = subdir.name
                        val description = loadDescription(frontendBase, contextName, messages)

                        html.append("<div class=\"context-card\">")
                        html.append("<h2><a href=\"/").append(escapeHtml(contextName)).append("/index.html\">")
                        html.append(escapeHtml(contextName))
                        html.append("</a></h2>")
                        html.append("<div class=\"description\">").append(description).append("</div>")
                        html.append("</div>\n")
                    }
                }
            } catch (e: IOException) {
                LOG.warn("Failed to list frontend contexts", e)
                html.append("<p class=\"no-contexts\">").append(text(messages, MessageKeys.LandingListError)).append("</p>")
            }
        }

        html.append(
            """
                </div>
            </body>
            </html>

            """.trimIndent(),
        )

        ctx.contentType("text/html; charset=UTF-8")
        ctx.result(html.toString())
    }

    /**
     * The description HTML snippet of a context, `deployment/<contextName>/context.html`; a fallback when it does not
     * exist.
     */
    private fun loadDescription(frontendBase: Path, contextName: String, messages: Messages): String {
        val descFile = frontendBase.resolve(contextName).resolve("context.html")
        if (descFile.isRegularFile()) {
            try {
                return descFile.readText().trim()
            } catch (e: IOException) {
                LOG.warn("Failed to read description file: {}", descFile, e)
            }
        }
        return "<em>" + text(messages, MessageKeys.LandingNoDescription) + "</em>"
    }
}
