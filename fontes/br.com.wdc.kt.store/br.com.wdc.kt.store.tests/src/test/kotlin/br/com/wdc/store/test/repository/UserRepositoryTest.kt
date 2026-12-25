package br.com.wdc.store.test.repository

import br.com.wdc.framework.api.security.PasswordUtil
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.StoredPasswords
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

class UserRepositoryTest : AbstractUserRepositoryTest() {

    companion object {
        private val env = TestEnvironment()

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    override fun repo(): UserRepository = env.userRepo

    // -- LOCAL mode only: through the REST API the password is never returned (see RestUserRepositoryTest) --

    private val digestProjection get() = User().apply { id = ProjectionValues.i64; password = ProjectionValues.str }

    @Test
    fun theVerifier_comesOnlyWhenProjected() = runBlocking {
        val stored = repo().fetch(UserCriteria().withUserName("admin").withProjection(digestProjection)).single()
        // the SCRAM verifier, not the password nor anything that signs in
        assertTrue(stored.password!!.startsWith("SCRAM-SHA-256\$"), stored.password)
        assertNull(repo().fetch(UserCriteria().withUserName("admin")).single().password)
    }

    @Test
    fun seededPasswords_areStoredAsVerifiers_eachWithItsOwnSalt() = runBlocking {
        val verifiers = listOf("admin", "jdoe", "jroe").map { user ->
            val stored = repo().fetch(UserCriteria().withUserName(user).withProjection(digestProjection)).single().password
            assertTrue(StoredPasswords.matches(stored, user), user)
            stored
        }
        assertEquals(3, verifiers.toSet().size)
    }

    @Test
    fun update_withoutProjection_writesThePasswordItCarries_andLeavesItWhenItCarriesNone() {
        runBlocking {
            val before = repo().fetchById(DBReset.JOHN_DOE_ID, digestProjection)!!.password

            // no password in the bean: the stored one stays (the default projection of a read does not carry it)
            assertTrue(repo().update(User().apply { id = DBReset.JOHN_DOE_ID; userName = "jdoe"; name = "Another Name"; roles = "CUSTOMER" }))
            assertEquals(before, repo().fetchById(DBReset.JOHN_DOE_ID, digestProjection)!!.password)

            // a field with a value is written, as through the API: the same update means the same on both sides
            assertTrue(repo().update(User().apply { id = DBReset.JOHN_DOE_ID; password = VERIFIER }))
            assertEquals(VERIFIER, repo().fetchById(DBReset.JOHN_DOE_ID, digestProjection)!!.password)

            // and what is not a verifier is refused here too, not silently left out
            assertFailsWith<InvalidRequestException> {
                repo().update(User().apply { id = DBReset.JOHN_DOE_ID; name = "Another Name"; password = "as-typed" })
            }
            assertEquals(VERIFIER, repo().fetchById(DBReset.JOHN_DOE_ID, digestProjection)!!.password)
        }
    }

    @Test
    fun update_withThePasswordProjected_writesIt() = runBlocking {
        val changes = User().apply { id = DBReset.JOHN_DOE_ID; password = VERIFIER }
        assertTrue(repo().update(changes, null, User().apply { password = ProjectionValues.str }))
        assertEquals(VERIFIER, repo().fetchById(DBReset.JOHN_DOE_ID, digestProjection)!!.password!!.trim())
    }

    @Test
    fun aPasswordThatIsNoVerifier_isNeverStored() = runBlocking {
        // as typed, it would be kept in the clear; anything else would be a login no one can use
        for (bad in listOf("secret", "", "   ")) {
            assertFailsWith<InvalidRequestException>(bad) {
                repo().insert(User().apply { userName = "plain"; password = bad; name = "Plain" })
            }
            assertFailsWith<InvalidRequestException>(bad) {
                repo().update(User().apply { id = DBReset.JOHN_DOE_ID; password = bad }, null, User().apply { password = ProjectionValues.str })
            }
        }
        assertEquals(0, repo().count(UserCriteria().withUserName("plain")))
        assertTrue(StoredPasswords.matches(repo().fetchById(DBReset.JOHN_DOE_ID, digestProjection)!!.password, "jdoe"))
    }

    @Test
    fun noPassword_neverClearsTheStoredOne() = runBlocking {
        val before = repo().fetchById(DBReset.JOHN_DOE_ID, digestProjection)!!.password
        val changes = User().apply { id = DBReset.JOHN_DOE_ID; name = "Renamed" }
        assertTrue(repo().update(changes, null, User().apply { name = ProjectionValues.str; password = ProjectionValues.str }))
        assertEquals(before, repo().fetchById(DBReset.JOHN_DOE_ID, digestProjection)!!.password)
    }
}
