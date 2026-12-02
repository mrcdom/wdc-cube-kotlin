package br.com.wdc.store.test.repository

import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.time.Clock
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * The edges of the data policies, with security on: what each role is one step away from and must not reach — a
 * manager and the users, anyone and the catalog's pictures, a customer and the purchases of the others.
 */
class PolicyBoundariesTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-rest-policy-boundaries", jwtSecret = "policy-boundaries-secret-0123456789abcdef")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val pv = ProjectionValues

    @AfterEach
    fun signOut() = env.logout()

    private fun assertHttp(status: Int, block: suspend () -> Unit) {
        val e = assertThrows(RuntimeException::class.java) { runBlocking { block() } }
        assertTrue(e.message!!.startsWith("HTTP $status"), "expected HTTP $status, got: ${e.message}")
    }

    /** Refused with 403, naming [field]. */
    private fun assertDeniedNaming(field: String, block: suspend () -> Unit) {
        val e = assertThrows(RuntimeException::class.java) { runBlocking { block() } }
        assertTrue(e.message!!.startsWith("HTTP 403") && "[$field]" in e.message!!, e.message)
    }

    /** A manager, created by the administrator, and signed in. */
    private fun signInAsManager(): Long = runBlocking {
        env.loginAs("admin")
        val manager = User().apply { userName = "manager"; password = env.authClient!!.encryptPassword("m4nager"); name = "Mary Major"; roles = "MANAGER" }
        assertTrue(env.userRepo.insert(manager))
        env.loginAs("manager", "m4nager")
        manager.id!!
    }

    private fun newItem(productId: Long, purchaseId: Long? = null) = PurchaseItem().apply {
        product = Product().apply { id = productId }
        amount = 1
        purchaseId?.let { purchase = Purchase().apply { id = it } }
    }

    private suspend fun itemsOf(purchaseId: Long): Int = env.purchaseItemRepo.count(PurchaseItemCriteria().withPurchaseId(purchaseId))

    // :: A manager and the users

    @Test
    fun manager_createsNoUser_andGivesThemselvesNoRole() {
        val managerId = signInAsManager()

        assertHttp(403) {
            env.userRepo.insert(User().apply { userName = "ally"; password = env.authClient!!.encryptPassword("s3cret"); name = "Ally"; roles = "ADMIN" })
        }
        assertHttp(403) {
            env.userRepo.update(
                newBean = User().apply { id = managerId; roles = "ADMIN" },
                oldBean = null,
                projection = User().apply { roles = pv.str },
            )
        }
        assertHttp(403) {
            env.userRepo.update(
                newBean = User().apply { id = DBReset.FULANO_ID; userName = "taken" },
                oldBean = null,
                projection = User().apply { userName = pv.str },
            )
        }
        assertHttp(403) { env.userRepo.delete(UserCriteria().withUserId(managerId)) }

        env.loginAs("admin")
        runBlocking {
            assertEquals(4, env.userRepo.count(UserCriteria()))
            assertEquals("MANAGER", env.userRepo.fetchById(managerId)!!.roles)
            assertEquals("fulano", env.userRepo.fetchById(DBReset.FULANO_ID)!!.userName)
        }
    }

    @Test
    fun manager_askingForTheRoles_getsOnlyTheirOwn() {
        val managerId = signInAsManager()

        runBlocking {
            // asked for by name, not by the default shape: still read row by row, by the grants that reach each one
            val projection = User().apply { id = pv.i64; name = pv.str; roles = pv.str }
            val users = env.userRepo.fetch(UserCriteria().withProjection(projection)).associateBy { it.id }
            assertEquals(4, users.size)
            assertEquals("MANAGER", users[managerId]!!.roles)
            assertNull(users[DBReset.ADMIN_ID]!!.roles)
            assertNull(users[DBReset.FULANO_ID]!!.roles)
            assertEquals("John Smith", users[DBReset.ADMIN_ID]!!.name)

            val admin = env.userRepo.fetchById(
                id = DBReset.ADMIN_ID,
                projection = User().apply { id = pv.i64; userName = pv.str; roles = pv.str },
            )!!
            assertEquals("a****", admin.userName)
            assertNull(admin.roles)
        }
    }

    @Test
    fun manager_findsNoOneByWhatTheyDoNotRead_notEvenByCounting() {
        val managerId = signInAsManager()

        runBlocking {
            // who the administrators are, and whether a login exists, is told by a count as well as by a row
            assertEquals(emptyList<User>(), env.userRepo.fetch(UserCriteria().withRoles("ADMIN")))
            assertEquals(0, env.userRepo.count(UserCriteria().withRoles("ADMIN")))
            assertEquals(0, env.userRepo.count(UserCriteria().withUserName("fulano")))
            assertEquals(0, env.userRepo.fetchPage(
                criteria = UserCriteria().withUserName("admin"),
                page = 0,
                pageSize = 10,
            ).totalItems)
            assertEquals(1, env.userRepo.count(UserCriteria().withRoles("MANAGER")), "their own row answers")
            assertEquals(listOf(managerId), env.userRepo.fetch(UserCriteria().withUserName("manager")).map { it.id })

            // the name they do read of everyone: filtering by it reaches everyone, the login still masked
            val byName = env.userRepo.fetch(UserCriteria().withName("John Doe"))
            assertEquals(listOf<Long?>(DBReset.FULANO_ID), byName.map { it.id })
            assertEquals("f*****", byName.single().userName)
            assertEquals(4, env.userRepo.fetch(UserCriteria().withOrderBy(UserCriteria.OrderBy.NAME_A_TO_Z)).size)
        }
    }

    // :: A customer and their own user

    @Test
    fun customer_changesNothingOfTheirOwnUser() {
        env.loginAs("fulano")

        assertHttp(403) {
            env.userRepo.update(
                newBean = User().apply { id = DBReset.FULANO_ID; name = "Sir John" },
                oldBean = null,
                projection = User().apply { name = pv.str },
            )
        }
        assertHttp(403) {
            env.userRepo.update(
                newBean = User().apply { id = DBReset.FULANO_ID; password = env.authClient!!.encryptPassword("another") },
                oldBean = null,
                projection = User().apply { password = pv.str },
            )
        }
        assertHttp(403) { env.userRepo.delete(UserCriteria().withUserId(DBReset.FULANO_ID)) }

        // still there, with the password it had
        env.loginAs("fulano")
        runBlocking { assertEquals("John Doe", env.userRepo.fetchById(DBReset.FULANO_ID)!!.name) }
    }

    @Test
    fun aPasswordThatDecryptsToBlanks_isRefused_andTheOldOneStays() {
        env.loginAs("admin")

        assertHttp(400) {
            env.userRepo.update(
                newBean = User().apply { id = DBReset.FULANO_ID; password = env.authClient!!.encryptPassword("   ") },
                oldBean = null,
                projection = User().apply { password = pv.str },
            )
        }
        assertHttp(400) {
            env.userRepo.insert(User().apply { userName = "blank"; password = env.authClient!!.encryptPassword(" "); name = "Blank"; roles = "CUSTOMER" })
        }
        runBlocking { assertEquals(3, env.userRepo.count(UserCriteria())) }
        env.loginAs("fulano")
    }

    // :: The catalog's pictures

    @Test
    fun everyRole_readsThePictureInTheProduct_andOnlyTheCatalogsKeepersWriteItThere() {
        val withImage = Product().apply { id = pv.i64; image = pv.bin }
        val replacement = byteArrayOf(4, 3, 2, 1)
        signInAsManager()

        val original = runBlocking {
            env.productRepo.fetchById(
                id = DBReset.COFFEE_MAKER_ID,
                projection = withImage,
            )!!.image
        }
        assertNotNull(original)

        env.loginAs("fulano")
        runBlocking {
            val seenByACustomer = env.productRepo.fetchById(
                id = DBReset.COFFEE_MAKER_ID,
                projection = withImage,
            )
            assertArrayEquals(original, seenByACustomer!!.image)
        }
        // the picture is a field like the others: the entity's update is no way around the image route's refusal
        assertHttp(403) {
            env.productRepo.update(
                newBean = Product().apply { id = DBReset.COFFEE_MAKER_ID; image = replacement },
                oldBean = null,
                projection = withImage,
            )
        }
        assertHttp(403) {
            env.productRepo.insert(Product().apply { name = "Mine"; price = 1.5; description = "d"; image = replacement })
        }
        runBlocking { assertArrayEquals(original, env.productRepo.fetchImage(DBReset.COFFEE_MAKER_ID)) }

        env.loginAs("manager", "m4nager")
        runBlocking {
            val updated = env.productRepo.update(
                newBean = Product().apply { id = DBReset.COFFEE_MAKER_ID; image = replacement },
                oldBean = null,
                projection = withImage,
            )
            assertTrue(updated)
            assertArrayEquals(replacement, env.productRepo.fetchImage(DBReset.COFFEE_MAKER_ID))
        }
    }

    // :: Purchases

    @Test
    fun manager_changesNoPurchaseAndNoItem_notEvenTheirOwn() {
        env.loginAs("admin")
        val bought = runBlocking {
            val manager = User().apply { userName = "manager"; password = env.authClient!!.encryptPassword("m4nager"); name = "Mary Major"; roles = "MANAGER" }
            assertTrue(env.userRepo.insert(manager))
            val purchase = Purchase().apply {
                user = User().apply { id = manager.id }
                items = mutableListOf(newItem(DBReset.WILSON_BALL_ID))
            }
            assertTrue(env.purchaseRepo.insert(purchase))
            purchase
        }

        env.loginAs("manager", "m4nager")
        val ownItem = runBlocking { env.purchaseItemRepo.fetch(PurchaseItemCriteria()).single() }
        assertHttp(403) {
            env.purchaseRepo.update(
                newBean = Purchase().apply { id = bought.id; buyDate = Clock.System.now() },
                oldBean = null,
                projection = Purchase().apply { buyDate = pv.instant },
            )
        }
        assertHttp(403) {
            env.purchaseItemRepo.update(
                newBean = PurchaseItem().apply { id = ownItem.id; amount = 9 },
                oldBean = null,
                projection = PurchaseItem().apply { amount = pv.i32 },
            )
        }
        assertHttp(403) { env.purchaseItemRepo.delete(PurchaseItemCriteria().withPurchaseItemId(ownItem.id)) }
        // nor a purchase with its items, as a customer's checkout sends it
        assertHttp(403) {
            env.purchaseRepo.insert(
                Purchase().apply {
                    user = User().apply { id = bought.user!!.id }
                    items = mutableListOf(newItem(DBReset.COFFEE_MAKER_ID))
                },
            )
        }
        // and of the others they see nothing
        runBlocking {
            assertNull(env.purchaseRepo.fetchById(DBReset.ADMIN_FIRST_PURCHASE_ID))
            assertNull(env.purchaseItemRepo.fetchById(DBReset.ADMIN_FIRST_PURCHASE_ITEM0_ID))
            assertEquals(1, env.purchaseRepo.count(PurchaseCriteria()))
        }

        env.loginAs("admin")
        runBlocking {
            assertEquals(1, env.purchaseItemRepo.fetchById(ownItem.id!!)!!.amount)
            assertEquals(3, env.purchaseRepo.count(PurchaseCriteria()))
        }
    }

    @Test
    fun aLineOfANewPurchase_thatNamesAStoredOne_isNotAddedToIt() {
        env.loginAs("admin")
        val before = runBlocking { itemsOf(DBReset.ADMIN_FIRST_PURCHASE_ID) }

        // a checkout whose line points to the administrator's receipt instead of the purchase it comes in
        env.loginAs("fulano")
        val purchase = Purchase().apply {
            user = User().apply { id = DBReset.FULANO_ID }
            items = mutableListOf(
                newItem(
                    productId = DBReset.FLASH_DRIVE_2GB_ID,
                    purchaseId = DBReset.ADMIN_FIRST_PURCHASE_ID,
                ),
            )
        }
        val accepted = try {
            runBlocking { env.purchaseRepo.insert(purchase) }
        } catch (e: RuntimeException) {
            // refusing it outright is as good; what matters is where the line ends up
            assertTrue(e.message!!.startsWith("HTTP 40"), e.message)
            false
        }

        env.loginAs("admin")
        runBlocking {
            assertEquals(before, itemsOf(DBReset.ADMIN_FIRST_PURCHASE_ID), "the stored receipt has the lines it had")
            if (accepted) {
                assertEquals(1, itemsOf(purchase.id!!), "the line belongs to the purchase it came in")
                assertEquals(DBReset.FULANO_ID, env.purchaseRepo.fetchById(purchase.id!!)!!.userId)
            } else {
                assertEquals(2, env.purchaseRepo.count(PurchaseCriteria()))
            }
        }
    }

    @Test
    fun customer_findsNoItemOfTheOthers_byBuyerOrByProduct() {
        env.loginAs("fulano")
        runBlocking {
            val purchase = Purchase().apply {
                user = User().apply { id = DBReset.FULANO_ID }
                items = mutableListOf(newItem(DBReset.FLASH_DRIVE_2GB_ID))
            }
            assertTrue(env.purchaseRepo.insert(purchase))

            assertEquals(0, env.purchaseItemRepo.count(PurchaseItemCriteria().withUserId(DBReset.ADMIN_ID)))
            assertEquals(emptyList<PurchaseItem>(), env.purchaseItemRepo.fetch(PurchaseItemCriteria().withUserId(DBReset.ADMIN_ID)))
            assertEquals(1, env.purchaseItemRepo.count(PurchaseItemCriteria().withUserId(DBReset.FULANO_ID)))
            assertEquals(1, env.purchaseItemRepo.count(PurchaseItemCriteria().withProductId(DBReset.FLASH_DRIVE_2GB_ID)))
            assertEquals(0, env.purchaseRepo.count(PurchaseCriteria().withUserId(DBReset.ADMIN_ID)))

            // the buyer of their purchase is themselves, by the user policy: in full, and never the password
            val withBuyer = Purchase().apply { id = pv.i64; user = User().apply { id = pv.i64; userName = pv.str; roles = pv.str } }
            val buyer = env.purchaseRepo.fetchById(
                id = purchase.id!!,
                projection = withBuyer,
            )!!.user!!
            assertEquals("fulano", buyer.userName)
            assertEquals("CUSTOMER", buyer.roles)
        }
        // as any client would send it: through the purchase, the password is as write-only as in the user itself
        assertDeniedNaming("password") {
            env.postJson(
                path = "/api/repo/purchase/fetch",
                body = """{"projection":{"id":1,"user":{"id":1,"password":"~"}}}""",
            )
        }
    }

    @Test
    fun aLineSentOnItsOwn_withAPurchaseThatNamesNone_isRefusedByThePolicy() {
        // an empty purchase has no key: taken for "a new one", the line passed the policy and only the column stopped it
        env.loginAs("fulano")
        assertHttp(403) {
            env.postJson(
                path = "/api/repo/purchase-item/insert",
                body = """{"amount":1,"product":{"id":${DBReset.FLASH_DRIVE_2GB_ID}},"purchase":{}}""",
            )
        }
    }
}
