package br.com.wdc.store.test.codec

import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCodec
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchase.PurchaseCodec
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCodec
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCodec
import br.com.wdc.store.domain.user.UserCriteria
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

/**
 * What a client sends of an entity it changed: the fields that differ from what it read, and only those — the server
 * writes what the projection marks. And what it never sends: alternative groups of criteria, which are the server's.
 */
class ChangedFieldsTest {

    private fun product() = Product().apply {
        id = 1L
        name = "Ball"
        price = 45.30
        description = "A ball"
        image = byteArrayOf(1, 2, 3)
    }

    private fun user() = User().apply {
        id = 1L
        userName = "fulano"
        name = "John Doe"
        password = "verifier-1"
        roles = "CUSTOMER"
    }

    private fun purchase() = Purchase().apply {
        id = 1L
        buyDate = Instant.fromEpochMilliseconds(1_000_000L)
        user = User().apply { id = 2L }
    }

    private fun item() = PurchaseItem().apply {
        id = 1L
        amount = 1
        price = 45.30
        product = Product().apply { id = 3L }
        purchase = Purchase().apply { id = 4L }
    }

    // :: Product

    @Test
    fun aProductReadAndNotChanged_marksNothing() {
        val projection = ProductCodec().computeProjection(
            newEntity = product(),
            oldEntity = product(),
        )

        assertNull(projection.name)
        assertNull(projection.price)
        assertNull(projection.description)
        assertNull(projection.image, "the same bytes in another array are the same image")
    }

    @Test
    fun eachProductFieldThatChanged_isMarked_andOnlyThat() {
        val codec = ProductCodec()
        fun marks(change: Product.() -> Unit): Product = codec.computeProjection(
            newEntity = product().apply(change),
            oldEntity = product(),
        )

        marks { name = "Other" }.let {
            assertNotNull(it.name)
            assertNull(it.price)
            assertNull(it.description)
            assertNull(it.image)
        }
        marks { price = 1.0 }.let {
            assertNotNull(it.price)
            assertNull(it.name)
        }
        marks { description = null }.let {
            assertNotNull(it.description, "a field emptied is a field changed")
            assertNull(it.name)
        }
        marks { image = byteArrayOf(1, 2, 4) }.let {
            assertNotNull(it.image)
            assertNull(it.description)
        }
        marks { image = null }.let { assertNotNull(it.image) }
    }

    // :: User

    @Test
    fun eachUserFieldThatChanged_isMarked_andOnlyThat() {
        val codec = UserCodec()
        fun marks(change: User.() -> Unit): User = codec.computeProjection(
            newEntity = user().apply(change),
            oldEntity = user(),
        )

        marks { }.let {
            assertNull(it.userName)
            assertNull(it.name)
            assertNull(it.password, "a password not typed again is not sent again")
            assertNull(it.roles)
        }
        marks { userName = "john" }.let {
            assertNotNull(it.userName)
            assertNull(it.password)
        }
        marks { name = "John Q. Doe" }.let {
            assertNotNull(it.name)
            assertNull(it.roles)
        }
        marks { password = "verifier-2" }.let {
            assertNotNull(it.password)
            assertNull(it.userName)
        }
        marks { roles = "CUSTOMER,MANAGER" }.let {
            assertNotNull(it.roles)
            assertNull(it.name)
        }
    }

    // :: Purchase

    @Test
    fun eachPurchaseFieldThatChanged_isMarked_andOnlyThat() {
        val codec = PurchaseCodec()
        fun marks(change: Purchase.() -> Unit): Purchase = codec.computeProjection(
            newEntity = purchase().apply(change),
            oldEntity = purchase(),
        )

        marks { }.let {
            assertNull(it.buyDate)
            assertNull(it.user)
        }
        marks { buyDate = Instant.fromEpochMilliseconds(2_000_000L) }.let {
            assertNotNull(it.buyDate)
            assertNull(it.user)
        }
        marks { user = User().apply { id = 9L } }.let {
            assertEquals(ProjectionValues.i64, it.user?.id, "the user is marked by its key")
            assertNull(it.buyDate)
        }
    }

    // :: Purchase item

    @Test
    fun eachItemFieldThatChanged_isMarked_andOnlyThat() {
        val codec = PurchaseItemCodec()
        fun marks(change: PurchaseItem.() -> Unit): PurchaseItem = codec.computeProjection(
            newEntity = item().apply(change),
            oldEntity = item(),
        )

        marks { }.let {
            assertNull(it.amount)
            assertNull(it.price)
            assertNull(it.product)
            assertNull(it.purchase)
        }
        marks { amount = 2 }.let {
            assertNotNull(it.amount)
            assertNull(it.price)
        }
        marks { price = 1.0 }.let {
            assertNotNull(it.price)
            assertNull(it.amount)
        }
        marks { product = Product().apply { id = 9L } }.let {
            assertEquals(ProjectionValues.i64, it.product?.id, "the product is marked by its key")
            assertNull(it.purchase)
        }
        marks { purchase = Purchase().apply { id = 9L } }.let {
            assertEquals(ProjectionValues.i64, it.purchase?.id, "the purchase is marked by its key")
            assertNull(it.product)
        }
    }

    @Test
    fun anItemFieldAskedFor_isWrittenEvenWithoutAValue() {
        val out = JsonStreamWriter()

        PurchaseItemCodec().writeEntityProjected(
            out = out,
            entity = PurchaseItem().apply { id = 5L },
            projection = PurchaseItem().apply { amount = ProjectionValues.i32; price = ProjectionValues.f64 },
        )

        assertEquals("""{"id":5,"amount":null,"price":null}""", out.result())
    }

    // :: Criteria

    @Test
    fun alternativeGroups_areNeverWrittenForTheWire() {
        fun out() = JsonStreamWriter().also { it.beginObject() }

        assertFailsWith<InvalidRequestException> {
            ProductCodec().writeCriteriaFields(
                out = out(),
                criteria = ProductCriteria().withAnyOf(listOf(ProductCriteria().withName("Ball"))),
            )
        }
        assertFailsWith<InvalidRequestException> {
            UserCodec().writeCriteriaFields(
                out = out(),
                criteria = UserCriteria().withAnyOf(listOf(UserCriteria().withUserName("fulano"))),
            )
        }
        assertFailsWith<InvalidRequestException> {
            PurchaseCodec().writeCriteriaFields(
                out = out(),
                criteria = PurchaseCriteria().withAnyOf(listOf(PurchaseCriteria().withUserId(1L))),
            )
        }
        assertFailsWith<InvalidRequestException> {
            PurchaseItemCodec().writeCriteriaFields(
                out = out(),
                criteria = PurchaseItemCriteria().withAnyOf(listOf(PurchaseItemCriteria().withAmount(1))),
            )
        }
    }
}
