package br.com.wdc.framework.auth

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.function.Registration
import kotlin.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A JWT secret is one: at least 32 bytes, and none of the examples' texts; the sign-in's settings refuse any other. */
class JwtSecretRuleTest {

    @Test
    fun aSecretOfThirtyTwoBytesOrMore_isAccepted() {
        assertNull(JwtSecretRule.refusalOf("0123456789abcdef0123456789abcdef"))
        assertNull(JwtSecretRule.refusalOf("f".repeat(64)))
        // bytes, not characters: sixteen two-byte letters are enough
        assertNull(JwtSecretRule.refusalOf("é".repeat(16)))
        assertEquals("f".repeat(64), JwtSecretRule.require("f".repeat(64)), "given back as it is")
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
    fun noSecret_isRefused() {
        for (none in listOf(null, "", "   ")) {
            val refused = assertFailsWith<IllegalStateException> { JwtSecretRule.require(none) }
            assertTrue("is not set" in refused.message!!, refused.message)
        }
    }

    @Test
    fun theTextOfAnExample_isRefused_asWhatItIs() {
        for (example in JwtSecretRule.PUBLIC_TEXTS) {
            val refusal = assertNotNull(JwtSecretRule.refusalOf(example))
            assertTrue("example" in refusal, refusal)
            assertNotNull(JwtSecretRule.refusalOf("  $example "), "spaces around it change nothing")
        }
    }

    @Test
    fun anApplicationsOwnExample_isRefusedWhenItSaysSo() {
        val own = "the-application-s-own-example-of-a-secret"
        assertNull(JwtSecretRule.refusalOf(own))
        val refusal = assertNotNull(JwtSecretRule.refusalOf(own, own))
        assertTrue("example" in refusal, refusal)
    }

    @Test
    fun theSignInsSettings_applyTheRule() {
        val users = object : AuthUsers {
            override fun byLogin(login: String): AuthUser? = null
            override fun byId(userId: Long): AuthUser? = null
        }
        for (none in listOf("short", JwtSecretRule.PUBLIC_TEXTS.first())) {
            assertFailsWith<IllegalStateException>(none) {
                AuthSettings(users, none, { error("no database") }, NeverScheduled)
            }
        }
        AuthSettings(users, "0123456789abcdef0123456789abcdef", { error("no database") }, NeverScheduled)
    }
}

/** A scheduler that runs nothing: the settings are made, never used. */
private object NeverScheduled : ScheduledExecutor {
    override fun execute(command: () -> Unit) = Registration.noop()
    override fun schedule(command: () -> Unit, delay: Duration) = Registration.noop()
    override fun scheduleAtFixedRate(command: () -> Unit, initialDelay: Duration, period: Duration) = Registration.noop()
    override fun scheduleWithFixedDelay(command: () -> Unit, initialDelay: Duration, delay: Duration) =
        Registration.noop()
}
