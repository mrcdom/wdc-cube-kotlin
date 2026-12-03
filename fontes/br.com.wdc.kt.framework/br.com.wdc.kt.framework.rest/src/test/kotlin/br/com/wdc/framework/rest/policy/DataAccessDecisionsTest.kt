package br.com.wdc.framework.rest.policy

import br.com.wdc.framework.domain.exception.AccessDeniedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Decisions of [DataAccess] at their edges: what a default shape does with a relation the requester does not read,
 * what an update may carry, which fields a refusal names, and what counts as reading.
 */
class DataAccessDecisionsTest {

    private fun policy(declare: DataPolicy.Builder<Customer, CustomerCriteria>.() -> Unit) = DataPolicy(CUSTOMER, declare)

    // :: Reading

    @Test
    fun inTheDefaultShape_aRelationTheRequesterDoesNotRead_goesByItsKey_andSuchACollectionLeaves() {
        runBlocking {
            // the role reads the order, but has no grant on customers nor on lines
            val orders = DataPolicy(ORDER) { grant("R") { read(Order::status, Order::customer, Order::lines) } }
            val criteria = OrderCriteria()
            val plan = orders.accessFor(me("R")).prepareRead(criteria)

            val fetched = criteria.projection!!
            assertEquals("~", fetched.status)
            assertNotNull(fetched.customer, "the customer is still told, by its key")
            assertNull(fetched.customer!!.name, "nothing of the customer is fetched")
            assertNull(fetched.customer!!.login)
            assertNull(fetched.lines, "a collection of rows that cannot be read is not fetched")

            val row = Order().apply {
                id = 1L
                status = "open"
                customer = Customer().apply { id = 2L; name = "C"; login = "c" }
                lines = mutableListOf(OrderLine().apply { id = 10L; quantity = 2 })
            }
            plan.apply(row)
            assertEquals("open", row.status)
            assertEquals(2L, row.customer!!.id)
            assertNull(row.customer!!.name, "whatever the repository brought of the customer leaves the response")
            assertNull(row.customer!!.login)
            assertNull(row.lines)
        }
    }

    @Test
    fun aGrantThatOnlyMasks_reads_andOneThatOnlyWrites_doesNot() {
        runBlocking {
            val masked = policy { grant("R") { mask(Mask.keepFirst(1), Customer::login) } }
            val plan = masked.accessFor(me("R")).prepareRead(CustomerCriteria().withProjection(Customer().apply { login = PV.str }))
            val row = plan.apply(Customer().apply { id = 1L; login = "jdoe" })
            assertEquals("j***", row.login)

            val writer = policy { grant("W") { create(Customer::name); update(Customer::name); delete() } }
            val e = assertFailsWith<AccessDeniedException> { writer.accessFor(me("W")).prepareRead(CustomerCriteria()) }
            assertTrue("not allowed to read customer" in e.message!!, e.message)
            assertFailsWith<AccessDeniedException> { writer.accessFor(me("W")).restrictCount(CustomerCriteria()) }
        }
    }

    @Test
    fun withoutSecurity_aWriteOnlyField_isClearedInTheRowsOfACollectionToo() {
        runBlocking {
            // the repository's default may bring the lines, and through them rows that carry a write-only field
            val owner = Customer().apply { id = 3L; name = "C"; secret = "digest" }
            val line = OrderLine().apply { id = 10L; quantity = 1; order = Order().apply { id = 2L; customer = owner } }
            val order = Order().apply { id = 1L; status = "open"; lines = mutableListOf(line) }

            ORDER_POLICY.unrestrictedAccess().prepareRead(OrderCriteria()).apply(order)

            assertNull(owner.secret)
            assertEquals("C", owner.name, "and nothing else is touched")
            assertEquals(1, order.lines!!.single().quantity)
        }
    }

    // :: Refusals name the fields at fault

    @Test
    fun aRefusal_namesOnlyTheFieldsNoGrantAllows() {
        runBlocking {
            val policy = policy { grant("R") { rows(OwnCustomer); read(Customer::name); update(Customer::name) } }
            val access = policy.accessFor(me("R"))

            // name is allowed, login is not: the client is told which one to drop
            val update = assertFailsWith<AccessDeniedException> {
                access.checkUpdate(
                    row = Customer().apply { id = ME; login = "x"; name = "y" },
                    changes = Customer().apply { login = PV.str; name = PV.str },
                ) { _, _ -> Customer().apply { id = ME } }
            }
            assertTrue("[login]" in update.message!!, update.message)

            val filter = assertFailsWith<AccessDeniedException> {
                access.prepareRead(CustomerCriteria().name.eq("x").login.eq("y"))
            }
            assertTrue("[login]" in filter.message!!, filter.message)
        }
    }

    // :: Updating

    @Test
    fun anUpdate_writesARelationByItsKeyOnly() {
        runBlocking {
            val access = ORDER_POLICY.accessFor(me("ADMIN"))
            val stored = Order().apply { id = 1L; status = "open" }

            // more than the key would look like a write of the customer, which an update of the order is not
            val e = assertFailsWith<AccessDeniedException> {
                access.checkUpdate(
                    row = Order().apply { id = 1L; customer = Customer().apply { id = 2L; name = "Renamed" } },
                    changes = Order().apply { customer = Customer() },
                ) { _, _ -> stored }
            }
            assertTrue("written by its key only" in e.message!!, e.message)

            access.checkUpdate(
                row = Order().apply { id = 1L; customer = Customer().apply { id = 2L } },
                changes = Order().apply { customer = Customer() },
            ) { _, _ -> stored }
        }
    }

    @Test
    fun anUpdate_isCheckedOnTheStoredRowWithItsKey_andNothingIsLoadedWhenNothingChanges() {
        runBlocking {
            val policy = policy { grant("R") { rows(OwnCustomer); read(Customer::name); update(Customer::name) } }
            val access = policy.accessFor(me("R"))

            // the scope is about the key: the row as it will be keeps the key of the stored one, and is still reached
            access.checkUpdate(
                row = Customer().apply { id = ME; name = "New" },
                changes = Customer().apply { name = PV.str },
            ) { _, _ -> Customer().apply { id = ME; name = "Old" } }

            access.checkUpdate(
                row = Customer().apply { id = ME },
                changes = Customer(),
            ) { _, _ -> error("an update that changes nothing has nothing to check") }
        }
    }

    // :: Declaration

    @Test
    fun onlyATextualFieldIsMasked_andAMaskMayKeepNothing() {
        val e = assertFailsWith<IllegalStateException> {
            DataPolicy(LINE) { grant("R") { mask(Mask.keepFirst(1), OrderLine::quantity) } }
        }
        assertTrue("not textual" in e.message!!, e.message)
        assertFailsWith<IllegalStateException> {
            DataPolicy(ORDER) { grant("R") { mask(Mask.keepFirst(1), Order::customer) } }
        }

        assertEquals("**", Mask.keepLast(0).apply("ab"))
        assertEquals("ab", Mask.keepLast(5).apply("ab"))
    }
}
