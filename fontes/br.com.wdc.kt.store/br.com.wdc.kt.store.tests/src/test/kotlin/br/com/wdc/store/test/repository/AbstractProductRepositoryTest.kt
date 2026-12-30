package br.com.wdc.store.test.repository

import br.com.wdc.store.persistence.repository.product.ProductImageCache
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.domain.projection.PV
import br.com.wdc.framework.domain.exception.BusinessException
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductCriteria.OrderBy
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.scripts.sgbd.DBReset
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

/**
 * The product repository contract. The subclasses say which way: straight to the implementation (LOCAL) or
 * through REST — the same cases must hold in both.
 *
 * Demo seed: Italian Design Coffee Maker (199.99), Wilson Ball (45.30), Thread Seal Tape (2.67) and
 * 2GB Flash Drive (16.00), with increasing ids in that order.
 */
abstract class AbstractProductRepositoryTest {

    protected abstract fun repo(): ProductRepository

    private suspend fun ids(criteria: ProductCriteria, offset: Int = 0, limit: Int = 0): List<Long?> =
        repo().fetch(criteria.withProjection(Product().apply { id = PV.i64 }), offset, limit).map { it.id }

    private fun byIdAsc() = ProductCriteria().withOrderBy(OrderBy.OLDEST_FIRST)

    private val coffeeMaker get() = DBReset.COFFEE_MAKER_ID
    private val ball get() = DBReset.WILSON_BALL_ID
    private val tape get() = DBReset.THREAD_SEAL_TAPE_ID
    private val flashDrive get() = DBReset.FLASH_DRIVE_2GB_ID

    // :: fetch

    @Test
    fun fetchAll_returnsFourProducts() = runBlocking {
        val products = repo().fetch(ProductCriteria())
        assertEquals(4, products.size)
    }

    @Test
    fun fetch_defaultProjection_bringsEverythingButTheImage() = runBlocking {
        val product = repo().fetch(ProductCriteria().withProductId(coffeeMaker)).single()
        assertEquals(coffeeMaker, product.id)
        assertEquals("Italian Design Coffee Maker", product.name)
        assertEquals(199.99, product.price!!, 0.001)
        assertTrue(product.description!!.contains("Makes up to 30 cups"))
        assertNull(product.image)
    }

    @Test
    fun fetchById_returnsCorrectProduct() = runBlocking {
        val product = repo().fetchById(coffeeMaker, null)
        assertNotNull(product)
        assertNotNull(product!!.name)
        assertNotNull(product.price)
    }

    @Test
    fun fetchById_nonExistent_returnsNull() = runBlocking {
        assertNull(repo().fetchById(Long.MAX_VALUE, null))
    }

    @Test
    fun fetchWithProjection_onlyRequestedFields() = runBlocking {
        val projection = Product().apply { id = PV.i64; name = PV.str }

        val product = repo().fetchById(flashDrive, projection)

        assertEquals(flashDrive, product!!.id)
        assertEquals("2GB Flash Drive", product.name)
        assertNull(product.price)
        assertNull(product.description)
    }

    @Test
    fun fetchWithProjection_withoutId_stillBringsTheId() = runBlocking {
        val product = repo().fetch(ProductCriteria().withProductId(ball).withProjection(Product().apply { name = PV.str })).single()
        assertEquals(ball, product.id)
        assertEquals("Wilson Ball", product.name)
    }

    @Test
    fun fetchByCriteria_productId() = runBlocking {
        val products = repo().fetch(ProductCriteria().withProductId(ball))
        assertEquals(1, products.size)
        assertEquals(ball, products[0].id)
    }

    @Test
    fun fetchWithOffsetAndLimit() = runBlocking {
        assertEquals(listOf<Long?>(coffeeMaker, ball), ids(byIdAsc(), limit = 2))
        assertEquals(listOf<Long?>(ball, tape), ids(byIdAsc(), offset = 1, limit = 2))
        assertEquals(listOf<Long?>(tape, flashDrive), ids(byIdAsc(), offset = 2))
        assertEquals(emptyList<Long?>(), ids(byIdAsc(), offset = 10, limit = 2))
    }

    @Test
    fun fetchPage_bringsTheSliceAndTheTotals() = runBlocking {
        val page = repo().fetchPage(byIdAsc(), page = 1, pageSize = 3)
        assertEquals(listOf<Long?>(flashDrive), page.items.map { it.id })
        assertEquals(1, page.page)
        assertEquals(2, page.totalPages)
        assertEquals(4, page.totalItems)

        val first = repo().fetchPage(byIdAsc(), page = 0, pageSize = 3)
        assertEquals(listOf<Long?>(coffeeMaker, ball, tape), first.items.map { it.id })
    }

    @Test
    fun fetchPage_countsOnlyWhatTheCriteriaSelects() = runBlocking {
        val cheap = ProductCriteria().withPrice { it.lt(50.0) }.withOrderBy(OrderBy.OLDEST_FIRST)
        val page = repo().fetchPage(cheap, page = 0, pageSize = 2)
        assertEquals(listOf<Long?>(ball, tape), page.items.map { it.id })
        assertEquals(3, page.totalItems)
        assertEquals(2, page.totalPages)
    }

    // :: orderings

    @Test
    fun orderBy_everyConstant() = runBlocking {
        assertEquals(listOf<Long?>(coffeeMaker, ball, tape, flashDrive), ids(ProductCriteria().withOrderBy(OrderBy.OLDEST_FIRST)))
        assertEquals(listOf<Long?>(flashDrive, tape, ball, coffeeMaker), ids(ProductCriteria().withOrderBy(OrderBy.NEWEST_FIRST)))
        assertEquals(listOf<Long?>(flashDrive, coffeeMaker, tape, ball), ids(ProductCriteria().withOrderBy(OrderBy.NAME_A_TO_Z)))
        assertEquals(listOf<Long?>(tape, flashDrive, ball, coffeeMaker), ids(ProductCriteria().withOrderBy(OrderBy.CHEAPEST_FIRST)))
        assertEquals(listOf<Long?>(coffeeMaker, ball, flashDrive, tape), ids(ProductCriteria().withOrderBy(OrderBy.MOST_EXPENSIVE_FIRST)))
    }

    // :: operators

    @Test
    fun criteria_isIn_andNe() = runBlocking {
        assertEquals(
            listOf<Long?>(coffeeMaker, tape),
            ids(byIdAsc().withProductId { it.isIn(coffeeMaker, tape, Long.MAX_VALUE) }),
        )
        assertEquals(
            listOf<Long?>(ball, flashDrive),
            ids(byIdAsc().withProductId { it.ne(coffeeMaker) }.withProductId { it.ne(tape) }),
        )
    }

    @Test
    fun criteria_isIn_emptySet_matchesNothing() = runBlocking {
        val none = { ProductCriteria().withProductId { it.isIn(emptyList()) } }
        assertEquals(emptyList<Long?>(), ids(none()))
        assertEquals(0, repo().count(none()))
        assertEquals(0, repo().delete(none()))
        assertEquals(0, repo().delete(ProductCriteria().withProductId { it.isIn() }))
        assertEquals(4, repo().count(ProductCriteria()))
        // null is "not provided": it does not filter
        assertEquals(4, repo().count(ProductCriteria().withProductId { it.isIn(null as Collection<Long>?) }))
    }

    @Test
    fun criteria_comparisons() = runBlocking {
        assertEquals(listOf<Long?>(coffeeMaker), ids(byIdAsc().withPrice { it.gt(45.30) }))
        assertEquals(listOf<Long?>(coffeeMaker, ball), ids(byIdAsc().withPrice { it.ge(45.30) }))
        assertEquals(listOf<Long?>(tape), ids(byIdAsc().withPrice { it.lt(16.0) }))
        assertEquals(listOf<Long?>(tape, flashDrive), ids(byIdAsc().withPrice { it.le(16.0) }))
    }

    @Test
    fun criteria_between_isInclusive_andAcceptsOpenBounds() = runBlocking {
        assertEquals(listOf<Long?>(ball, flashDrive), ids(byIdAsc().withPrice { it.between(16.0, 45.30) }))
        assertEquals(listOf<Long?>(coffeeMaker, ball), ids(byIdAsc().withPrice { it.between(45.30, null) }))
        assertEquals(listOf<Long?>(tape, flashDrive), ids(byIdAsc().withPrice { it.between(null, 16.0) }))
        assertEquals(4, ids(byIdAsc().withPrice { it.between(null, null) }).size)
    }

    @Test
    fun criteria_successiveRequestsAreAnd_orIsPerField_andFieldsAreAlwaysAnd() = runBlocking {
        assertEquals(
            listOf<Long?>(ball, flashDrive),
            ids(byIdAsc().withPrice { it.ge(16.0) }.withPrice { it.le(45.30) }),
        )
        assertEquals(
            listOf<Long?>(coffeeMaker, tape),
            ids(byIdAsc().withPrice { it.or().lt(16.0) }.withPrice { it.gt(45.30) }),
        )
        assertEquals(
            listOf<Long?>(coffeeMaker),
            ids(
                byIdAsc()
                    .withPrice { it.or().lt(16.0) }
                    .withPrice { it.gt(45.30) }
                    .withName { it.startingWith("ital") }
            ),
        )
    }

    @Test
    fun criteria_emptyAndCleared_filterNothing() = runBlocking {
        assertEquals(4, ids(ProductCriteria()).size)
        val criteria = byIdAsc().withProductId { it.eq(coffeeMaker) }
        assertEquals(1, ids(criteria).size)
        criteria.productId.clear()
        assertEquals(4, ids(criteria).size)
        // a null value adds no condition
        assertEquals(4, ids(ProductCriteria().withProductId(null).withName(null).withPrice { it.ge(null) }).size)
    }

    // :: text

    @Test
    fun criteria_text() = runBlocking {
        assertEquals(listOf<Long?>(ball), ids(byIdAsc().withName { it.startingWith("wilson") }))
        // two conditions on the same field hold together: names with "o" and with "n"
        assertEquals(
            listOf<Long?>(coffeeMaker, ball),
            ids(byIdAsc().withName { it.containing("o") }.withName { it.containing("n") }),
        )
        assertEquals(
            listOf<Long?>(coffeeMaker, tape),
            ids(
                byIdAsc()
                    .withDescription { it.containing("Drip-stop") }
                    .withDescription { it.or().containing("Tigre") }
            ),
        )
        assertEquals(listOf<Long?>(flashDrive), ids(byIdAsc().withName { it.ilike("2gb flash%") }))
        assertEquals(listOf<Long?>(flashDrive), ids(byIdAsc().withName { it.eq("2GB Flash Drive") }))
        // wildcards are part of the value: without them, like is equality
        assertEquals(emptyList<Long?>(), ids(byIdAsc().withDescription { it.like("Brand: Tigre") }))
        assertEquals(listOf<Long?>(tape), ids(byIdAsc().withDescription { it.like("%Brand: Tigre%") }))
        // like is case-sensitive
        assertEquals(emptyList<Long?>(), ids(byIdAsc().withDescription { it.like("%brand: tigre%") }))
        assertEquals(listOf<Long?>(tape), ids(byIdAsc().withDescription { it.ilike("%brand: tigre%") }))
    }

    @Test
    fun aNameIsComparedAsWritten_andLeavingCaseAsideIsAskedFor() {
        runBlocking {
            // the same on H2 and on PostgreSQL: eq, isIn and like see the case of the name
            assertEquals(emptyList<Long?>(), ids(byIdAsc().withName { it.eq("wilson ball") }))
            assertEquals(listOf<Long?>(ball), ids(byIdAsc().withName { it.eq("Wilson Ball") }))
            assertEquals(
                listOf<Long?>(ball),
                ids(byIdAsc().withName { it.isIn(listOf("Wilson Ball", "thread seal tape")) }),
            )
            assertEquals(emptyList<Long?>(), ids(byIdAsc().withName { it.like("wilson%") }))
            assertEquals(listOf<Long?>(ball), ids(byIdAsc().withName { it.like("Wilson%") }))
            assertEquals(
                listOf<Long?>(coffeeMaker, ball, tape, flashDrive),
                ids(byIdAsc().withName { it.ne("wilson ball") }),
            )
            // ilike, containing and startingWith do not
            assertEquals(listOf<Long?>(ball), ids(byIdAsc().withName { it.ilike("wilson ball") }))
            assertEquals(listOf<Long?>(ball), ids(byIdAsc().withName { it.containing("SON B") }))
            assertEquals(listOf<Long?>(ball), ids(byIdAsc().withName { it.startingWith("WILSON") }))
        }
    }

    @Test
    fun twoNamesThatDifferOnlyInCase_areTwoNames() {
        runBlocking {
            val shouting = Product().apply { name = "WILSON BALL"; price = 1.5; description = "another one" }
            assertTrue(repo().insert(shouting))

            assertEquals(listOf<Long?>(ball), ids(byIdAsc().withName { it.eq("Wilson Ball") }))
            assertEquals(listOf<Long?>(shouting.id), ids(byIdAsc().withName { it.eq("WILSON BALL") }))
            assertEquals(
                1,
                repo().delete(ProductCriteria().withProductId(shouting.id).withName { it.eq("WILSON BALL") }),
                "the name narrows the key",
            )
            assertEquals(listOf<Long?>(ball), ids(byIdAsc().withName { it.ilike("wilson ball") }))
        }
    }

    @Test
    fun criteria_emptyText_filtersNothing() = runBlocking {
        assertEquals(
            4,
            ids(
                ProductCriteria()
                    .withName { it.containing("") }
                    .withName { it.startingWith(null) }
                    .withDescription { it.like("") }
            ).size,
        )
    }

    // :: count

    @Test
    fun countAll_returnsFour() = runBlocking {
        assertEquals(4, repo().count(ProductCriteria()))
    }

    @Test
    fun countByProductId_returnsOne() = runBlocking {
        assertEquals(1, repo().count(ProductCriteria().withProductId(coffeeMaker)))
    }

    @Test
    fun countNonExistent_returnsZero() = runBlocking {
        assertEquals(0, repo().count(ProductCriteria().withProductId(Long.MAX_VALUE)))
    }

    @Test
    fun count_honoursTheOperators() = runBlocking {
        assertEquals(3, repo().count(ProductCriteria().withPrice { it.lt(100.0) }))
    }

    // :: image

    @Test
    fun insert_leavesThePriceAsTheRowKeepsIt() {
        runBlocking {
            // the column keeps two decimal places: the bean says what a read of the row says, not what was sent
            val product = Product().apply { name = "Rounded"; price = 2.676; description = "Three decimal places" }
            assertTrue(repo().insert(product))
            assertEquals(2.68, product.price)
            assertEquals(product.price, repo().fetchById(product.id!!)!!.price)
        }
    }

    @Test
    fun insert_givesBackThePriceTheColumnKept_halfACentUp() = runBlocking {
        val product = Product().apply { name = "Half a cent"; price = 2.675; description = "Halfway between two cents" }
        assertTrue(repo().insert(product))
        assertEquals(2.68, product.price)
        assertEquals(product.price, repo().fetchById(product.id!!)!!.price)
    }

    @Test
    fun fetchImage_returnsNonNullForSeededProduct() = runBlocking {
        val image = repo().fetchImage(coffeeMaker)
        assertNotNull(image)
        assertTrue(image!!.isNotEmpty())
    }

    @Test
    fun fetchImage_nonExistent_isNotFound_notNoImage() {
        // by HTTP it was a 500, and the client took a 404 for "no image" (204)
        // (a block body: a test method that returns a value — here, the exception — is not run by JUnit)
        assertThrows(NotFoundException::class.java) {
            runBlocking { repo().fetchImage(Long.MAX_VALUE) }
        }
    }

    @Test
    fun updateImage_replacesTheImage_withItsRealSize() = runBlocking {
        val image = ByteArray(1500) { (it % 127).toByte() }
        assertTrue(repo().updateImage(ball, image))
        assertArrayEquals(image, repo().fetchImage(ball))
        // the rest of the product does not change
        assertEquals("Wilson Ball", repo().fetchById(ball)!!.name)
    }

    @Test
    fun theImage_travelsInTheEntity_whenWrittenOrAskedFor() = runBlocking {
        val product = Product().apply { name = "With photo"; price = 3.5; description = "d"; image = byteArrayOf(1, 2, 3) }
        assertTrue(repo().insert(product))
        assertArrayEquals(byteArrayOf(1, 2, 3), repo().fetchImage(product.id!!))

        val withImage = Product().apply { id = PV.i64; image = PV.bin }
        assertArrayEquals(byteArrayOf(1, 2, 3), repo().fetchById(product.id!!, withImage)!!.image)
        assertNull(repo().fetchById(product.id!!)!!.image, "the default projection leaves it out")

        assertTrue(repo().update(Product().apply { id = product.id; image = byteArrayOf(9) }, null, withImage))
        assertArrayEquals(byteArrayOf(9), repo().fetchImage(product.id!!))
    }

    @Test
    fun anEmptyImage_isNoImage() = runBlocking {
        assertTrue(repo().updateImage(tape, ByteArray(0)))
        assertNull(repo().fetchImage(tape))
        val product = Product().apply { name = "Empty photo"; price = 1.0; description = "d"; image = ByteArray(0) }
        assertTrue(repo().insert(product))
        assertNull(repo().fetchImage(product.id!!))
    }

    @Test
    fun insertedProduct_hasNoImage() = runBlocking {
        val product = Product().apply { name = "No photo"; price = 1.0; description = "d" }
        repo().insert(product)
        assertNull(repo().fetchImage(product.id!!))
    }

    // :: insert

    @Test
    fun insert_withProjection_writesOnlyTheMarkedFields() = runBlocking {
        val product = Product().apply { name = "With photo"; price = 3.5; description = "d"; image = byteArrayOf(1, 2, 3) }
        val projection = Product().apply { name = ""; price = 0.0; description = "" }
        assertTrue(repo().insert(product, projection))
        assertNotNull(product.id, "the key comes back")
        assertNull(repo().fetchImage(product.id!!), "outside the projection: not written")
        assertEquals("With photo", repo().fetchById(product.id!!)!!.name)
    }

    @Test
    fun insert_newProduct() = runBlocking {
        val product = Product().apply {
            name = "USB Keyboard"
            price = 89.90
            description = "Mechanical keyboard"
        }

        assertTrue(repo().insert(product))
        assertNotNull(product.id)

        val fetched = repo().fetchById(product.id!!, null)
        assertEquals("USB Keyboard", fetched!!.name)
        assertEquals(89.90, fetched.price!!, 0.001)
        assertTrue(fetched.description!!.contains("keyboard"))
    }

    @Test
    fun aSliceTheRepositoryDoesNotTake_isRefused_theSameInProcessAndThroughRest() = runBlocking {
        assertFailsWith<InvalidRequestException> { repo().fetch(byIdAsc(), offset = -1, limit = 0) }
        assertFailsWith<InvalidRequestException> { repo().fetch(byIdAsc(), offset = 0, limit = -1) }
        assertFailsWith<InvalidRequestException> { repo().fetch(byIdAsc(), offset = 0, limit = 1001) }
        assertFailsWith<InvalidRequestException> { repo().fetchPage(byIdAsc(), page = 0, pageSize = 0) }
        assertFailsWith<InvalidRequestException> { repo().fetchPage(byIdAsc(), page = -1, pageSize = 2) }
        assertEquals(4, repo().fetch(byIdAsc(), offset = 0, limit = 1000).size)
    }

    @Test
    fun insert_textWithHalfASurrogatePair_isRefused_andTheTableStillReads() = runBlocking {
        // H2 would store it and then fail every JSON read of the row: the whole listing of products
        assertFailsWith<InvalidRequestException> {
            repo().insert(Product().apply { name = "a\uD800b"; price = 1.0; description = "x" })
        }
        assertEquals(4, repo().fetch(byIdAsc(), 0, 0).size)
    }

    @Test
    fun insert_aNumberThatIsNotFinite_isRefused() = runBlocking {
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY)) {
            assertFailsWith<InvalidRequestException> {
                repo().insert(Product().apply { name = "x"; price = bad; description = "x" })
            }
        }
        assertEquals(4, repo().count(ProductCriteria()))
    }

    @Test
    fun insert_withoutARequiredField_isTheRequestsFault() = runBlocking {
        // NAME is NOT NULL: the database refuses, and that is a 400 (InvalidRequestException), not a server failure
        assertFailsWith<InvalidRequestException> {
            repo().insert(Product().apply { price = 1.0; description = "no name" })
        }
        assertEquals(4, repo().count(ProductCriteria()))
    }

    // :: update

    @Test
    fun update_existingProduct() = runBlocking {
        val original = repo().fetchById(flashDrive, null)!!

        val updated = Product().apply {
            id = original.id
            name = "USB Flash Drive 4GB"
            price = 35.0
            description = original.description
        }
        assertTrue(repo().update(updated, original))

        val fetched = repo().fetchById(flashDrive, null)
        assertEquals("USB Flash Drive 4GB", fetched!!.name)
        assertEquals(35.0, fetched.price!!, 0.001)
        assertEquals(original.description, fetched.description)
    }

    @Test
    fun update_withProjection_changesOnlyTheMarkedFields() = runBlocking {
        val original = repo().fetchById(flashDrive)!!

        val changes = Product().apply { id = flashDrive; name = "Only the name"; price = 999.0 }
        assertTrue(repo().update(changes, null, Product().apply { name = PV.str }))

        val fetched = repo().fetchById(flashDrive)!!
        assertEquals("Only the name", fetched.name)
        assertEquals(original.price!!, fetched.price!!, 0.001)
        assertEquals(original.description, fetched.description)
    }

    @Test
    fun update_withoutProjectionNorOldBean_writesOnlyTheFieldsWithValue() = runBlocking {
        val original = repo().fetchById(flashDrive)!!
        // a bean read with a narrow projection (id, name), changed and sent back: what it did not read must not be cleared
        assertTrue(repo().update(Product().apply { id = flashDrive; name = "Only the name, no projection" }))

        val fetched = repo().fetchById(flashDrive)!!
        assertEquals("Only the name, no projection", fetched.name)
        assertEquals(original.price!!, fetched.price!!, 0.001)
        assertEquals(original.description, fetched.description)
    }

    @Test
    fun update_withoutChanges_returnsFalse() = runBlocking {
        val original = repo().fetchById(flashDrive)!!
        val same = Product().apply { id = original.id; name = original.name; price = original.price; description = original.description }
        assertFalse(repo().update(same, original))
    }

    @Test
    fun update_nonExistent_returnsFalse() = runBlocking {
        val ghost = Product().apply { id = Long.MAX_VALUE; name = "x"; price = 1.0; description = "d" }
        assertFalse(repo().update(ghost))
    }

    @Test
    fun update_withoutId_isRefused() = runBlocking<Unit> {
        assertThrows(BusinessException::class.java) {
            runBlocking { repo().update(Product().apply { name = "no id" }) }
        }
    }

    // :: insertOrUpdate

    @Test
    fun insertOrUpdate_insertsWhenThereIsNoOldBean() = runBlocking {
        val product = Product().apply {
            name = "Mouse Wireless"
            price = 49.90
            description = "Wireless mouse"
        }

        assertTrue(repo().insertOrUpdate(product, null))
        assertNotNull(product.id)
        assertEquals(5, repo().count(ProductCriteria()))
    }

    @Test
    fun insertOrUpdate_updatesWhenThereIsAnOldBean() = runBlocking {
        val original = repo().fetchById(tape, null)!!

        val product = Product().apply {
            id = tape
            name = "Thread Seal Tape Premium"
            price = 12.0
            description = original.description
        }
        assertTrue(repo().insertOrUpdate(product, original))

        assertEquals("Thread Seal Tape Premium", repo().fetchById(tape, null)!!.name)
        assertEquals(4, repo().count(ProductCriteria()))
    }

    // :: delete

    @Test
    fun aDescription_keepsOnlyTheAllowedMarkup_whenWrittenAndWhenChanged() = runBlocking {
        val hostile = "<p>Hi <b>there</b></p><script>alert(1)</script><img src=x onerror=alert(1)><a href=\"javascript:alert(1)\">x</a>"
        val product = Product().apply { name = "Markup"; price = 1.0; description = hostile }
        assertTrue(repo().insert(product))
        val description = Product().apply { this.description = PV.str }
        assertEquals("<p>Hi <b>there</b></p><a rel=\"nofollow\">x</a>", repo().fetchById(product.id!!, description)!!.description)

        assertTrue(repo().update(Product().apply { id = product.id; this.description = "<ul><li onclick=\"x()\">one</li></ul>" }, null, description))
        assertEquals("<ul><li>one</li></ul>", repo().fetchById(product.id!!, description)!!.description)
    }

    @Test
    fun delete_byCriteria() = runBlocking {
        val keyboard = Product().apply { name = "Keyboard"; price = 80.0; description = "d" }
        val mouse = Product().apply { name = "Mouse"; price = 40.0; description = "d" }
        repo().insert(keyboard)
        repo().insert(mouse)

        assertEquals(1, repo().delete(ProductCriteria().withProductId(keyboard.id)))
        // any field picks: which products a delete may take is the action's to say
        assertEquals(1, repo().delete(ProductCriteria().withName { it.eq("Mouse") }))
        assertEquals(4, repo().count(ProductCriteria()))
    }

    @Test
    fun delete_dropsTheImagesOfTheRowsItDeleted_andNoOther() = runBlocking {
        val keyboard = Product().apply { name = "Keyboard"; price = 80.0; description = "d" }
        val mouse = Product().apply { name = "Mouse"; price = 40.0; description = "d" }
        repo().insert(keyboard)
        repo().insert(mouse)
        for (id in listOf(keyboard.id!!, mouse.id!!, ball)) {
            ProductImageCache.put(id, null, byteArrayOf(1), ProductImageCache.generation())
        }
        val told = mutableListOf<Long?>()
        ProductImageCache.onChanged { told += it }.use {
            assertEquals(2, repo().delete(ProductCriteria().withProductId { it.isIn(keyboard.id!!, mouse.id!!, Long.MAX_VALUE) }))
        }
        assertEquals(setOf<Long?>(keyboard.id, mouse.id), told.toSet())
        assertNull(ProductImageCache[keyboard.id!!])
        assertNull(ProductImageCache[mouse.id!!])
        assertNotNull(ProductImageCache[ball])
        assertEquals(4, repo().count(ProductCriteria()))
    }

    @Test
    fun deleteNonExistent_returnsZero() = runBlocking {
        assertEquals(0, repo().delete(ProductCriteria().withProductId(Long.MAX_VALUE)))
    }

    @Test
    fun delete_withEmptyCriteria_isRefused_andDeletesNothing() = runBlocking {
        assertThrows(BusinessException::class.java) {
            runBlocking { repo().delete(ProductCriteria()) }
        }
        // criteria with only an ordering still has no filter
        assertThrows(BusinessException::class.java) {
            runBlocking { repo().delete(ProductCriteria().withOrderBy(OrderBy.OLDEST_FIRST)) }
        }
        assertEquals(4, repo().count(ProductCriteria()))
    }

    /** A field set and then cleared filters nothing, and alternative groups alone do not count: the delete is refused. */
    @Test
    fun delete_withAFieldCleared_andOnlyAlternativeGroups_isRefused() = runBlocking {
        val criteria = ProductCriteria().withName("Coffee").withAnyOf(ProductCriteria().withProductId(coffeeMaker))
        criteria.name.clear()
        val refusal = assertThrows(BusinessException::class.java) { runBlocking { repo().delete(criteria) } }
        assertEquals("delete of Product without any criterion", refusal.message)
        assertEquals(4, repo().count(ProductCriteria()))
    }

    @Test
    fun deleteOfAProductAPurchaseHolds_isRefused_andTheProductAndItsImageStay() = runBlocking {
        ProductImageCache.put(coffeeMaker, null, byteArrayOf(1, 2, 3), ProductImageCache.generation())
        assertNotNull(ProductImageCache[coffeeMaker])

        // outside a transaction too: the refused delete leaves the row, and no image goes from the cache
        assertThrows(BusinessException::class.java) {
            runBlocking { repo().delete(ProductCriteria().withProductId(coffeeMaker)) }
        }
        assertNotNull(repo().fetchById(coffeeMaker, null))
        assertNotNull(ProductImageCache[coffeeMaker])
    }

    @Test
    fun anImageWrittenToNoProduct_dropsNothingFromTheCache() = runBlocking {
        ProductImageCache.put(coffeeMaker, null, byteArrayOf(1, 2, 3), ProductImageCache.generation())

        assertFalse(repo().updateImage(Long.MAX_VALUE, byteArrayOf(9)))
        assertNotNull(ProductImageCache[coffeeMaker])
    }

    // :: the image cache

    @Test
    fun anImageRead_isKept_theOriginalAndEachSize_andTheNextReadIsTheKeptOne() = runBlocking {
        val original = repo().fetchImage(coffeeMaker)!!
        assertArrayEquals(original, ProductImageCache[coffeeMaker], "the original, as read")
        val small = repo().fetchImage(coffeeMaker, 32)!!
        assertArrayEquals(small, ProductImageCache[coffeeMaker, 32], "and the size asked for, made from it")
        assertTrue(small.size < original.size, "scaled down")

        // what is kept is what is answered: the database is not read again
        ProductImageCache.put(coffeeMaker, 32, byteArrayOf(7), ProductImageCache.generation())
        assertArrayEquals(byteArrayOf(7), repo().fetchImage(coffeeMaker, 32))
    }

    @Test
    fun insideATransaction_theImageIsTheDatabases_andIsNotKept() = runBlocking {
        ProductImageCache.put(ball, null, byteArrayOf(7), ProductImageCache.generation())
        StoreTransactions.BEAN.get().required {
            assertNotNull(repo().fetchImage(coffeeMaker))
            assertFalse(repo().fetchImage(ball).contentEquals(byteArrayOf(7)), "the database's, not the kept one")
        }
        assertNull(ProductImageCache[coffeeMaker], "what a transaction read is not kept")
    }

    @Test
    fun anImageIsResized_toOnePixelOrMore() {
        assertThrows(InvalidRequestException::class.java) { runBlocking { repo().fetchImage(coffeeMaker, 0) } }
    }

    @Test
    fun aProductWithoutAnImage_isReadAgain_notKept() = runBlocking {
        assertTrue(repo().updateImage(tape, ByteArray(0)))
        assertNull(repo().fetchImage(tape, 64))
        assertNull(ProductImageCache[tape])
        assertNull(ProductImageCache[tape, 64])
    }
}
