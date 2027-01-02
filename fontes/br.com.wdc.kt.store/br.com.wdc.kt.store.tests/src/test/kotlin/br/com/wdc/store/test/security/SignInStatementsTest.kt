package br.com.wdc.store.test.security

import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.api.security.Scram
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.api.session.SignIn
import br.com.wdc.framework.api.session.SignInChallenge
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * What a sign-in kept signed in asks the database. The challenge: the user and its nonce. The sign-in: the failure
 * counted ahead, the user, the nonce used up, the count cleared, the session, the user read again (a change committed
 * meanwhile ends the session), the persistent sign-in — and the answer greets the user read last.
 */
class SignInStatementsTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-sign-in-statements")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        /** A read of the users' table by a condition, however the dialect quotes it. */
        private val USER_READ = Regex("""^select .* from (\S+\.)?"?EN_USER"? where """, RegexOption.IGNORE_CASE)
    }

    private val actions = LocalActionRunner(StoreApiImpls.REGISTRY.get()!!.invoker())

    /** What [work] answered, and the statements it sent the database, in their order. */
    private class Ran<T>(val result: T, val sql: List<String>)

    private fun <T> statementsOf(work: suspend () -> T): Ran<T> {
        val sql = Collections.synchronizedList(ArrayList<String>())
        val recorder = object : ExecuteListener {
            override fun executeStart(ctx: ExecuteContext) {
                sql += ctx.sql().orEmpty()
            }
        }
        val configuration = StoreDSLContext.BEAN.get().configuration()
        val before = configuration.executeListenerProviders()
        configuration.set(*before, DefaultExecuteListenerProvider(recorder))
        val result = try {
            runBlocking { work() }
        } finally {
            configuration.set(*before)
        }
        return Ran(result, sql.toList())
    }

    @Test
    fun aSignIn_takesTwoStatementsForItsChallenge_andSevenForItself() {
        val challenge = statementsOf { actions.run(SignInChallenge("jdoe")).challenge }
        assertEquals(2, challenge.sql.size, challenge.sql.joinToString("\n"))

        val given = challenge.result
        val proof = Scram(JceCryptoProvider()).respond("jdoe", "jdoe", given.nonce, given.salt, given.iterations).proof
        val signIn = statementsOf { actions.run(SignIn(SignIn.Credentials("jdoe", proof, given.nonce))).signedIn }
        val sql = signIn.sql
        assertEquals(7, sql.size, sql.joinToString("\n"))
        assertEquals(
            2,
            sql.count { USER_READ.containsMatchIn(it) },
            "the user read for the proof, and again once the session is made: " + sql.joinToString("\n"),
        )
        assertEquals(1, sql.count { "AUTH_NONCE" in it.uppercase() }, "the nonce used up in one statement")
        assertEquals(DBReset.JOHN_DOE_ID, signIn.result.user.id)
    }
}
