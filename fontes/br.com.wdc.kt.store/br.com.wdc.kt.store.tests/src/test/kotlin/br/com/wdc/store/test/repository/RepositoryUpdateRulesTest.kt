package br.com.wdc.store.test.repository

import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * What an update writes, in the server's process: only what it was given, nothing on a row that is not there, and
 * never a value the insert would have refused.
 */
class RepositoryUpdateRulesTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-update-rules")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private const val NO_SUCH_ID = 987_654L
        private const val WILSON_BALL_PRICE = 45.30
    }

    /** The purchase with its date and its user's id. */
    private suspend fun purchase(id: Long): Purchase? = env.purchaseRepo.fetchById(
        id = id,
        projection = Purchase().apply {
            this.id = ProjectionValues.i64
            buyDate = ProjectionValues.instant
            user = User().apply { this.id = ProjectionValues.i64 }
        },
    )

    // :: A row that is not there

    @Test
    fun anUpdateOfARowThatIsNotThere_answersFalse() {
        runBlocking {
            val purchase = Purchase().apply { id = NO_SUCH_ID; user = User().apply { id = DBReset.JOHN_DOE_ID } }
            assertFalse(env.purchaseRepo.update(purchase), "purchase")

            val item = PurchaseItem().apply { id = NO_SUCH_ID; amount = 2 }
            assertFalse(env.purchaseItemRepo.update(item), "purchase item")

            val user = User().apply { id = NO_SUCH_ID; name = "Nobody" }
            assertFalse(env.userRepo.update(user), "user")
        }
    }

    // :: Only the fields with a value

    @Test
    fun aPurchaseUpdate_withoutProjectionNorOldBean_writesOnlyTheFieldsWithValue() {
        runBlocking {
            val id = DBReset.ADMIN_FIRST_PURCHASE_ID
            val before = assertNotNull(purchase(id))

            val moved = Purchase().apply { this.id = id; user = User().apply { this.id = DBReset.JOHN_DOE_ID } }
            assertTrue(env.purchaseRepo.update(moved))

            val after = assertNotNull(purchase(id))
            assertEquals(DBReset.JOHN_DOE_ID, after.userId)
            assertEquals(before.buyDate, after.buyDate, "the date, not given, stays")
        }
    }

    @Test
    fun anItemUpdate_withoutProjectionNorOldBean_writesOnlyTheFieldsWithValue() {
        runBlocking {
            val id = DBReset.ADMIN_SECOND_PURCHASE_ITEM0_ID

            assertTrue(env.purchaseItemRepo.update(PurchaseItem().apply { this.id = id; amount = 7 }))

            val after = assertNotNull(env.purchaseItemRepo.fetchById(id))
            assertEquals(7, after.amount)
            assertEquals(DBReset.ADMIN_SECOND_PURCHASE_ID, after.purchaseId, "the purchase, not given, stays")
            assertEquals(DBReset.WILSON_BALL_ID, after.productId, "and the product")
            assertEquals(WILSON_BALL_PRICE, after.price, "and the price")
        }
    }

    // :: What an insert refuses, an update refuses

    @Test
    fun anItemUpdate_toAQuantityThatIsNotPositive_isRefused_andTheRowKeepsItsQuantity() {
        runBlocking {
            val id = DBReset.ADMIN_FIRST_PURCHASE_ITEM0_ID
            for (bad in listOf(0, -1)) {
                assertFailsWith<InvalidRequestException> {
                    env.purchaseItemRepo.update(PurchaseItem().apply { this.id = id; amount = bad })
                }
            }
            assertEquals(1, assertNotNull(env.purchaseItemRepo.fetchById(id)).amount)
        }
    }

    @Test
    fun anItemUpdate_withAPriceNoNumberHolds_isRefused_thoughThePriceWrittenIsTheProducts() {
        runBlocking {
            val id = DBReset.ADMIN_FIRST_PURCHASE_ITEM0_ID
            for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY)) {
                assertFailsWith<InvalidRequestException> {
                    env.purchaseItemRepo.update(PurchaseItem().apply { this.id = id; price = bad })
                }
            }
            assertEquals(200.0, assertNotNull(env.purchaseItemRepo.fetchById(id)).price)
        }
    }

    // :: A product's description

    @Test
    fun aDescriptionWithHalfASurrogatePair_isRefused_notCleanedIntoSomethingElse() {
        runBlocking {
            assertFailsWith<InvalidRequestException> {
                env.productRepo.insert(Product().apply { name = "Half"; price = 1.0; description = "a\uD800b" })
            }
            assertFailsWith<InvalidRequestException> {
                env.productRepo.insert(Product().apply { name = "Half"; price = 1.0; description = "ends with a half \uD83D" })
            }
            assertFailsWith<InvalidRequestException> {
                env.productRepo.insert(Product().apply { name = "Half"; price = 1.0; description = "\uDE00 starts with one" })
            }
            assertEquals(4, env.productRepo.count(ProductCriteria()))
        }
    }

    @Test
    fun aDescriptionWithACharacterOutsideTheBasicPlane_isStillCleaned() {
        runBlocking {
            val product = Product().apply {
                name = "Smile"
                price = 1.0
                description = "😀 <b>hi</b><script>alert(1)</script>"
            }
            assertTrue(env.productRepo.insert(product))

            val fetched = env.productRepo.fetchById(
                id = product.id!!,
                projection = Product().apply { description = ProjectionValues.str },
            )
            val stored = assertNotNull(fetched).description!!
            assertTrue("<b>hi</b>" in stored, stored)
            assertFalse("script" in stored, stored)
        }
    }
}
