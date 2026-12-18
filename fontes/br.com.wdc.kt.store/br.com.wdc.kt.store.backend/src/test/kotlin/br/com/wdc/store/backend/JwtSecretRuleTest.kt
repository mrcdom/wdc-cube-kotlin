package br.com.wdc.store.backend

import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.config.AppConfig
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The backend starts only with a JWT secret that is one: at least 32 bytes, and not the example's text. Without any,
 * it starts only when the configuration says the run is insecure on purpose.
 */
class JwtSecretRuleTest {

    private val secretBefore = StoreConfig.jwtSecret

    @AfterTest
    fun restoreTheSecret() {
        StoreConfig.Internals.setJwtSecret(secretBefore)
    }

    /** The backend's context for a configuration with [secret] and the given `[security]` lines. */
    private fun contextWith(secret: String?, vararg securityLines: String): BusinessContext {
        val file = Files.createTempFile("application", ".toml")
        try {
            Files.writeString(file, (listOf("[security]") + securityLines).joinToString("\n"))
            StoreConfig.Internals.setJwtSecret(secret)
            return BusinessContext(AppConfig.load(file))
        } finally {
            Files.delete(file)
        }
    }

    @Test
    fun aSecretOfThirtyTwoBytesOrMore_isAccepted() {
        assertNull(JwtSecretRule.refusalOf("0123456789abcdef0123456789abcdef"))
        assertNull(JwtSecretRule.refusalOf("f".repeat(64)))
        // bytes, not characters: sixteen two-byte letters are enough
        assertNull(JwtSecretRule.refusalOf("é".repeat(16)))
    }

    @Test
    fun aShorterSecret_isRefused_namingTheKeyAndTheRule_notTheValue() {
        for (short in listOf("s3cret", "0123456789abcdef0123456789abcde", "é".repeat(15) + "x")) {
            val refusal = assertNotNull(JwtSecretRule.refusalOf(short), short)
            assertTrue("security.jwt.secret" in refusal, refusal)
            assertTrue("32 bytes" in refusal, refusal)
            assertFalse(short in refusal, "the value does not go to the log")
        }
    }

    @Test
    fun theTextOfTheExampleConfiguration_isRefused_asWhatItIs() {
        val refusal = assertNotNull(JwtSecretRule.refusalOf(JwtSecretRule.EXAMPLE_VALUE))
        assertTrue("security.jwt.secret" in refusal, refusal)
        assertTrue("example" in refusal, refusal)
        assertNotNull(JwtSecretRule.refusalOf("  ${JwtSecretRule.EXAMPLE_VALUE} "), "spaces around it change nothing")
    }

    @Test
    fun theExampleConfiguration_showsTheTextTheRuleRefuses() {
        // the rule names the example's text: if the example changes, the rule has to follow
        val example = generateSequence(java.io.File("").absoluteFile) { it.parentFile }
            .map { it.resolve("work/config/application.example.toml") }
            .first { it.isFile }
        val shown = example.readLines().single { it.trimStart('#', ' ').startsWith("jwt.secret") }
        assertEquals("\"${JwtSecretRule.EXAMPLE_VALUE}\"", shown.substringAfter('=').trim())
    }

    @Test
    fun theBackend_doesNotStart_withASecretThatIsNone() {
        val tooShort = assertFailsWith<IllegalStateException> { contextWith(secret = "only-twenty-two-bytes!").start() }
        assertTrue("at least 32 bytes" in tooShort.message!!, tooShort.message)

        val example = assertFailsWith<IllegalStateException> { contextWith(secret = JwtSecretRule.EXAMPLE_VALUE).start() }
        assertTrue("example configuration" in example.message!!, example.message)

        // saying the run is insecure does not make a weak secret a good one: the API would look protected
        val insecureToo = assertFailsWith<IllegalStateException> {
            contextWith("only-twenty-two-bytes!", "insecure = true").start()
        }
        assertTrue("at least 32 bytes" in insecureToo.message!!, insecureToo.message)
    }

    @Test
    fun withoutASecret_theBackendStartsOnlyWhenToldTheRunIsInsecure() {
        val refused = assertFailsWith<IllegalStateException> { contextWith(secret = null).requireSecurityOrInsecure() }
        assertTrue("security.jwt.secret is not set" in refused.message!!, refused.message)
        assertFailsWith<IllegalStateException> { contextWith("   ", "insecure = false").requireSecurityOrInsecure() }

        for (none in listOf(null, "")) {
            val local = contextWith(none, "insecure = true")
            local.requireSecurityOrInsecure()
            // a key of its own, made now: one that passes the rule, and another on each run
            val made = StoreConfig.jwtSecret!!
            assertTrue(local.keyMadeAtStartup)
            assertNull(JwtSecretRule.refusalOf(made))
            assertNotEquals(made, contextWith(none, "insecure = true").also { it.requireSecurityOrInsecure() }.let { StoreConfig.jwtSecret })
        }
    }

    @Test
    fun aLocalRun_isOneInstance() {
        val refused = assertFailsWith<IllegalStateException> {
            contextWith(null, "insecure = true", "[cluster]", "peers = [\"http://127.0.0.1:9999\"]").requireSecurityOrInsecure()
        }
        assertTrue("cluster.peers needs security.jwt.secret" in refused.message!!, refused.message)
    }

    @Test
    fun aGoodSecret_passesTheCheck() {
        contextWith(secret = "0123456789abcdef0123456789abcdef").requireSecurityOrInsecure()
        contextWith("0123456789abcdef0123456789abcdef", "insecure = true").requireSecurityOrInsecure()
    }
}
