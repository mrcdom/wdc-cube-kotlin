package br.com.wdc.store.backend

import br.com.wdc.store.backend.JavalinApplication.CorsSettings
import br.com.wdc.framework.domain.config.AppConfig
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The CORS policy comes from `server.cors.*`, and any origin never goes with credentials. */
class CorsSettingsTest {

    private fun config(vararg entries: Pair<String, String>): AppConfig {
        // an empty file of its own, read and gone: the entries are what the test sets
        val file = Files.createTempFile("application", ".toml")
        try {
            return entries.fold(AppConfig.load(file)) { config, (key, value) -> config.withOverride(key, value) }
        } finally {
            Files.delete(file)
        }
    }

    @Test
    fun withNoKey_theDefaultOriginsGetTheHeaders_withCredentials() {
        assertEquals(CorsSettings.DEFAULT, CorsSettings.of(config()))
    }

    @Test
    fun theListedOrigins_replaceTheDefaults() {
        val cors = CorsSettings.of(config("server.cors.allowedHosts" to """["https://app.example.org", "*.example.com"]"""))
        assertEquals(listOf("https://app.example.org", "*.example.com"), cors.allowedHosts)
        assertTrue(cors.allowCredentials)
    }

    @Test
    fun anyOrigin_goesWithoutCredentials_unlessTheyAreAskedFor_andThenTheStartStops() {
        assertFalse(CorsSettings.of(config("server.cors.allowAll" to "true")).allowCredentials)
        assertFailsWith<IllegalArgumentException> {
            CorsSettings.of(config("server.cors.allowAll" to "true", "server.cors.allowCredentials" to "true"))
        }
    }

    @Test
    fun anEntryThatIsNoOrigin_stopsTheStart_namingTheKey() {
        val refused = assertFailsWith<IllegalArgumentException> {
            CorsSettings.of(config("server.cors.allowedHosts" to """["https://app.example.org/admin"]"""))
        }
        assertTrue(refused.message.orEmpty().startsWith("server.cors.allowedHosts: Not a valid origin"), "${refused.message}")
    }
}
