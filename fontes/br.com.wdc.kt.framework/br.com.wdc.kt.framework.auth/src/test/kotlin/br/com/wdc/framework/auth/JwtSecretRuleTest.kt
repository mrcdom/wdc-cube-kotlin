package br.com.wdc.framework.auth

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.function.Registration
import kotlin.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A JWT secret is at least 32 bytes and none of the public texts, and the sign-in's settings refuse another. */
class JwtSecretRuleTest {

    @Test
    fun aJwtSecret_mustBeLongEnough_andNotThePublicTexts() {
        assertFailsWith<IllegalStateException> { JwtSecretRule.require(null) }
        assertFailsWith<IllegalStateException> { JwtSecretRule.require("  ") }
        assertFailsWith<IllegalStateException> { JwtSecretRule.require("x".repeat(31)) }
        // the example the configuration shows, with the spaces a copy may bring: refused as the example's
        val example = assertFailsWith<IllegalStateException> { JwtSecretRule.require("  a-long-random-secret ") }
        assertTrue("the example's" in example.message!!, example.message)
        val secret = "x".repeat(JwtSecretRule.MIN_BYTES)
        assertEquals(secret, JwtSecretRule.require(secret))

        // none: said so, whether absent, empty or blank
        for (none in listOf(null, "", "   ")) {
            val refused = assertFailsWith<IllegalStateException> { JwtSecretRule.require(none) }
            assertTrue("is not set" in refused.message!!, refused.message)
        }
        // bytes, not characters: sixteen two-byte letters are enough, fifteen and one more are not
        assertEquals("é".repeat(16), JwtSecretRule.require("é".repeat(16)))
        for (short in listOf("s3cret", "0123456789abcdef0123456789abcde", "é".repeat(15) + "x")) {
            val refused = assertFailsWith<IllegalStateException>(short) { JwtSecretRule.require(short) }
            assertTrue("security.jwt.secret" in refused.message!!, refused.message)
            assertTrue("32 bytes" in refused.message!!, refused.message)
            assertFalse(short in refused.message!!, "the value does not go to the log")
        }
    }

    @Test
    fun anApplicationsOwnExample_isRefusedToo() {
        val own = "petshop-example-secret-0123456789abcdef"
        assertEquals(own, JwtSecretRule.require(own))
        val failure = assertFailsWith<IllegalStateException> { JwtSecretRule.require(" $own", own) }
        assertTrue("the example's" in failure.message!!, failure.message)
    }

    @Test
    fun theSignInSettings_refuseAWeakSecret() {
        val users = object : AuthUsers {
            override fun byLogin(login: String): AuthUser? = null
            override fun byId(userId: Long): AuthUser? = null
        }
        assertFailsWith<IllegalStateException> { AuthSettings(users, "short", { error("no database") }, NeverScheduled) }
        assertFailsWith<IllegalStateException> {
            AuthSettings(users, "a-long-random-secret", { error("no database") }, NeverScheduled)
        }
        // and take one that follows the rule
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
