package br.com.wdc.store.test.repository

import br.com.wdc.framework.api.security.PasswordVerifiers
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.framework.domain.exception.BusinessException
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.domain.user.UserCriteria.OrderBy
import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.scripts.sgbd.DBReset
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/**
 * The user repository contract, valid straight on the implementation (LOCAL) and through REST.
 *
 * Demo seed, in id order: admin "John Smith" (ADMIN), jdoe "John Doe" (CUSTOMER) and
 * jroe "Jane Roe" (CUSTOMER).
 */
abstract class AbstractUserRepositoryTest {

    /** What the repository stores: a SCRAM verifier (through REST, the server makes one of whatever comes). */
    protected val VERIFIER: String = PasswordVerifiers.fromPassword("secret")

    protected abstract fun repo(): UserRepository

    private suspend fun ids(criteria: UserCriteria, offset: Int = 0, limit: Int = 0): List<Long?> =
        repo().fetch(criteria.withProjection(User().apply { id = ProjectionValues.i64 }), offset, limit).map { it.id }

    private fun byIdAsc() = UserCriteria().withOrderBy(OrderBy.OLDEST_FIRST)

    private val admin get() = DBReset.ADMIN_ID
    private val jdoe get() = DBReset.JOHN_DOE_ID
    private val jroe get() = DBReset.JANE_ROE_ID

    // :: fetch

    @Test
    fun fetchAll_returnsAllSeededUsers() = runBlocking {
        assertEquals(3, repo().fetch(UserCriteria()).size)
    }

    @Test
    fun fetch_defaultProjection_bringsEverythingButThePassword() = runBlocking {
        val user = repo().fetch(UserCriteria().withUserId(admin)).single()
        assertEquals(admin, user.id)
        assertEquals("admin", user.userName)
        assertEquals("John Smith", user.name)
        assertEquals("ADMIN", user.roles)
        assertNull(user.password)
    }

    @Test
    fun fetchById_returnsCorrectUser() = runBlocking {
        val user = repo().fetchById(admin, null)
        assertEquals("admin", user!!.userName)
        assertEquals("John Smith", user.name)
    }

    @Test
    fun fetchById_nonExistent_returnsNull() = runBlocking {
        assertNull(repo().fetchById(Long.MAX_VALUE, null))
    }

    @Test
    fun fetchWithProjection_onlyRequestedFields() = runBlocking {
        val pv = ProjectionValues
        val user = repo().fetchById(admin, User().apply { id = pv.i64; userName = pv.str })
        assertEquals(admin, user!!.id)
        assertEquals("admin", user.userName)
        assertNull(user.name)
        assertNull(user.roles)
    }

    @Test
    fun fetchByCriteria_userName() = runBlocking {
        val users = repo().fetch(UserCriteria().withUserName("jdoe"))
        assertEquals(1, users.size)
        assertEquals(jdoe, users[0].id)
    }

    @Test
    fun fetchWithOffsetAndLimit() = runBlocking {
        assertEquals(listOf<Long?>(jdoe), ids(byIdAsc(), offset = 1, limit = 1))
        assertEquals(listOf<Long?>(admin, jdoe), ids(byIdAsc(), limit = 2))
        assertEquals(listOf<Long?>(jroe), ids(byIdAsc(), offset = 2))
    }

    @Test
    fun fetchPage_bringsTheSliceAndTheTotals() = runBlocking {
        val page = repo().fetchPage(byIdAsc(), page = 1, pageSize = 2)
        assertEquals(listOf<Long?>(jroe), page.items.map { it.id })
        assertEquals(2, page.totalPages)
        assertEquals(3, page.totalItems)
    }

    // :: orderings

    @Test
    fun orderBy_everyConstant() = runBlocking {
        assertEquals(listOf<Long?>(admin, jdoe, jroe), ids(UserCriteria().withOrderBy(OrderBy.OLDEST_FIRST)))
        assertEquals(listOf<Long?>(jroe, jdoe, admin), ids(UserCriteria().withOrderBy(OrderBy.NEWEST_FIRST)))
        // Jane Roe, John Doe, John Smith
        assertEquals(listOf<Long?>(jroe, jdoe, admin), ids(UserCriteria().withOrderBy(OrderBy.NAME_A_TO_Z)))
        // admin, jdoe, jroe
        assertEquals(listOf<Long?>(admin, jdoe, jroe), ids(UserCriteria().withOrderBy(OrderBy.LOGIN_A_TO_Z)))
    }

    // :: operators and text

    @Test
    fun criteria_identityAndComparison() = runBlocking {
        assertEquals(listOf<Long?>(admin, jroe), ids(byIdAsc().also { it.userId.isIn(admin, jroe, Long.MAX_VALUE) }))
        assertEquals(listOf<Long?>(jdoe, jroe), ids(byIdAsc().also { it.userId.ne(admin) }))
        assertEquals(listOf<Long?>(jdoe, jroe), ids(byIdAsc().also { it.userId.gt(admin) }))
        assertEquals(listOf<Long?>(admin, jdoe), ids(byIdAsc().also { it.userId.between(admin, jdoe) }))
    }

    @Test
    fun criteria_text() = runBlocking {
        assertEquals(listOf<Long?>(jdoe), ids(byIdAsc().also { it.name.startingWith("john d") }))
        assertEquals(listOf<Long?>(jdoe, jroe), ids(byIdAsc().also { it.name.containing("OE") }))
        assertEquals(listOf<Long?>(admin), ids(byIdAsc().also { it.name.like("John S%") }))
        assertEquals(emptyList<Long?>(), ids(byIdAsc().also { it.name.like("john s%") }))
        assertEquals(listOf<Long?>(admin), ids(byIdAsc().also { it.name.ilike("john s%") }))
        assertEquals(listOf<Long?>(admin, jroe), ids(byIdAsc().also { it.userName.or().eq("admin"); it.userName.startingWith("jr") }))
    }

    @Test
    fun criteria_roles() = runBlocking {
        assertEquals(listOf<Long?>(admin), ids(byIdAsc().withRoles("ADMIN")))
        assertEquals(listOf<Long?>(jdoe, jroe), ids(byIdAsc().also { it.roles.containing("customer") }))
        assertEquals(emptyList<Long?>(), ids(byIdAsc().also { it.roles.isNull() }))
    }

    @Test
    fun criteria_fieldsAreAlwaysAnd_andEmptyValuesFilterNothing() = runBlocking {
        assertEquals(emptyList<Long?>(), ids(byIdAsc().withUserName("admin").withRoles("CUSTOMER")))
        assertEquals(3, ids(UserCriteria().withUserId(null).withUserName(null).also { it.name.containing("") }).size)
    }

    // :: count

    @Test
    fun countAll_returnsThree() = runBlocking {
        assertEquals(3, repo().count(UserCriteria()))
    }

    @Test
    fun countByUserId_returnsOne() = runBlocking {
        assertEquals(1, repo().count(UserCriteria().withUserId(admin)))
    }

    @Test
    fun countByNonExistentId_returnsZero() = runBlocking {
        assertEquals(0, repo().count(UserCriteria().withUserId(Long.MAX_VALUE)))
    }

    // :: insert

    @Test
    fun insert_newUser() = runBlocking {
        val user = User().apply {
            userName = "newuser"
            password = VERIFIER
            name = "New User"
            roles = "CUSTOMER"
        }

        assertTrue(repo().insert(user))
        assertNotNull(user.id)

        val fetched = repo().fetchById(user.id!!, null)!!
        assertEquals("newuser", fetched.userName)
        assertEquals("New User", fetched.name)
        assertEquals("CUSTOMER", fetched.roles)
        assertNull(fetched.password)
    }

    // :: update

    @Test
    fun insert_withoutRoles_isACustomer() = runBlocking {
        val user = User().apply { userName = "noroles"; password = VERIFIER; name = "No Roles" }

        assertTrue(repo().insert(user))

        assertEquals("CUSTOMER", repo().fetchById(user.id!!, null)!!.roles, "the column's default")
    }

    @Test
    fun update_existingUser() = runBlocking {
        val original = repo().fetchById(admin)!!

        val updated = User().apply {
            id = original.id
            userName = original.userName
            name = "Changed Name"
            roles = original.roles
        }
        assertTrue(repo().update(updated, original, repo().ownFieldsProjection()))

        val fetched = repo().fetchById(admin)!!
        assertEquals("Changed Name", fetched.name)
        assertEquals("admin", fetched.userName)
    }

    @Test
    fun update_withProjection_changesOnlyTheMarkedFields_andCanSetNull() = runBlocking {
        val changes = User().apply { id = jdoe; name = "Only the name"; userName = "ignored"; roles = null }
        assertTrue(repo().update(changes, null, User().apply { name = ProjectionValues.str; roles = ProjectionValues.str }))

        val fetched = repo().fetchById(jdoe)!!
        assertEquals("Only the name", fetched.name)
        assertEquals("jdoe", fetched.userName)
        assertNull(fetched.roles)
    }

    @Test
    fun update_withoutChanges_returnsFalse() = runBlocking {
        val original = repo().fetchById(jdoe)!!
        val same = User().apply { id = original.id; userName = original.userName; name = original.name; roles = original.roles }
        assertFalse(repo().update(same, original))
    }

    @Test
    fun update_withoutId_isRefused() = runBlocking<Unit> {
        assertThrows(BusinessException::class.java) {
            runBlocking { repo().update(User().apply { name = "no id" }) }
        }
    }

    // :: insertOrUpdate

    @Test
    fun insertOrUpdate_insertsWhenThereIsNoOldBean() = runBlocking {
        val user = User().apply { userName = "iou_user"; password = VERIFIER; name = "IOU Test" }

        assertTrue(repo().insertOrUpdate(user, null))
        assertNotNull(user.id)
        assertEquals("IOU Test", repo().fetchById(user.id!!, null)!!.name)
    }

    @Test
    fun insertOrUpdate_updatesWhenThereIsAnOldBean() = runBlocking {
        val original = repo().fetchById(admin)!!
        val user = User().apply { id = admin; userName = "admin"; name = "Updated Admin"; roles = original.roles }

        assertTrue(repo().insertOrUpdate(user, original))

        assertEquals("Updated Admin", repo().fetchById(admin, null)!!.name)
        assertEquals(3, repo().count(UserCriteria()))
    }

    // :: delete

    @Test
    fun deleteByUserId_noFkDependency() = runBlocking {
        assertEquals(1, repo().delete(UserCriteria().withUserId(jroe)))
        assertEquals(2, repo().count(UserCriteria()))
    }

    @Test
    fun deleteNonExistent_returnsZero() = runBlocking {
        assertEquals(0, repo().delete(UserCriteria().withUserId(Long.MAX_VALUE)))
    }

    @Test
    fun delete_withEmptyCriteria_isRefused_andDeletesNothing() = runBlocking {
        assertThrows(BusinessException::class.java) {
            runBlocking { repo().delete(UserCriteria()) }
        }
        assertEquals(3, repo().count(UserCriteria()))
    }

    @Test
    fun delete_byAnyField_takesTheUsersItPicks() = runBlocking {
        // which users a delete may take is the action's to say: the repository deletes what the criteria picks
        assertEquals(1, repo().delete(UserCriteria().withUserName("jroe")))
        assertEquals(2, repo().count(UserCriteria()))
        assertEquals(0, repo().count(UserCriteria().withUserName("jroe")))
    }

    @Test
    fun aLoginTooLongToSignInWith_isRefused_whereItWouldBeWritten() = runBlocking {
        // stored, it could never sign in: a sign-in challenge and the failed sign-ins keep at most 100 characters of it
        val tooLong = "u".repeat(101)
        val refused = assertFailsWith<InvalidRequestException> {
            repo().insert(User().apply { userName = tooLong; name = "Too long"; password = VERIFIER; roles = "CUSTOMER" })
        }
        assertEquals("The login is longer than 100 characters", refused.message)
        assertFailsWith<InvalidRequestException> {
            repo().update(User().apply { id = DBReset.JOHN_DOE_ID; userName = tooLong })
        }
        assertEquals(0, repo().count(UserCriteria().withUserName(tooLong)))
        Unit
    }

    @Test
    fun aLoginWhoseLowerCaseIsTooLongToSignInWith_isRefusedToo() {
        runBlocking {
            // 60 letters that are two characters each in lower case: the challenge keeps the login as a sign-in compares it
            val growsInLowerCase = "\u0130".repeat(60)
            assertFailsWith<InvalidRequestException> {
                repo().insert(User().apply { userName = growsInLowerCase; name = "Grows"; password = VERIFIER; roles = "CUSTOMER" })
            }
            assertEquals(3, repo().count(UserCriteria()))
        }
    }

    @Test
    fun aLoginIsOneUsers_howeverItIsTyped() {
        runBlocking {
            // another case, spaces around: to a sign-in they are all "admin", which is taken
            for (taken in listOf("admin", "ADMIN", "  Admin ")) {
                assertFailsWith<InvalidRequestException>(taken) {
                    repo().insert(User().apply { userName = taken; name = "Another Admin"; password = VERIFIER; roles = "CUSTOMER" })
                }
            }
            assertFailsWith<InvalidRequestException> {
                repo().update(User().apply { id = jdoe; userName = "Admin" }, null, User().apply { userName = ProjectionValues.str })
            }
            assertEquals(3, repo().count(UserCriteria()))
            assertEquals("jdoe", repo().fetchById(jdoe, null)!!.userName)
        }
    }

    @Test
    fun aUsersOwnLogin_canBeWrittenAnotherWay_andIsKeptAsWritten() {
        runBlocking {
            assertTrue(repo().update(User().apply { id = jdoe; userName = "Jdoe" }, null, User().apply { userName = ProjectionValues.str }))
            assertEquals("Jdoe", repo().fetchById(jdoe, null)!!.userName)

            // and the login it left is free again, while the one it took is not
            assertTrue(repo().update(User().apply { id = jdoe; userName = "john.doe" }, null, User().apply { userName = ProjectionValues.str }))
            assertTrue(repo().insert(User().apply { userName = "JDOE"; name = "Another One"; password = VERIFIER; roles = "CUSTOMER" }))
            assertFailsWith<InvalidRequestException> {
                repo().insert(User().apply { userName = "John.Doe"; name = "A Third"; password = VERIFIER; roles = "CUSTOMER" })
            }
        }
    }

    @Test
    fun aFilterByLogin_isExact_unlikeASignIn() {
        runBlocking {
            assertEquals(listOf<Long?>(admin), ids(UserCriteria().withUserName("admin")))
            assertEquals(emptyList<Long?>(), ids(UserCriteria().withUserName("ADMIN")))
            assertEquals(emptyList<Long?>(), ids(UserCriteria().withUserName("admin ")))
            assertEquals(listOf<Long?>(admin), ids(byIdAsc().also { it.userName.ilike("ADMIN") }), "leaving case aside is asked for")
        }
    }

}
