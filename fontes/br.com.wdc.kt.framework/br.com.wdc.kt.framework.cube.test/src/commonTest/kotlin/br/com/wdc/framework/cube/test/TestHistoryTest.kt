package br.com.wdc.framework.cube.test

import br.com.wdc.framework.cube.HistoryReplace
import br.com.wdc.framework.cube.test.TestHistory.Change
import br.com.wdc.framework.cube.test.TestHistory.Step
import kotlin.test.Test
import kotlin.test.assertEquals

/** A publication that replaces entries up to a place: what it leaves in the history. */
class TestHistoryTest {

    private companion object {
        /** The places of a record and what opens over it. */
        val UP_TO_RECORD = HistoryReplace(null, setOf("record", "page", "dialog"))

        fun opened(vararg addresses: String): TestHistory {
            val history = TestHistory()
            history.start(addresses[0])
            for (address in addresses.drop(1)) history.publish(address, null)
            history.clearChanges()
            return history
        }
    }

    @Test
    fun theAddressOfTheEntryBeforeTheRecord_goesBackToIt() {
        val history = opened("list", "record?id=7", "page?id=7", "dialog?id=7")

        history.publish("list", UP_TO_RECORD)

        assertEquals(0, history.currentIndex)
        assertEquals(listOf(Change(Step.BACK, "list")), history.changes)
    }

    @Test
    fun anotherAddress_takesThePlaceOfTheEntryWhereTheRecordBegan() {
        val history = opened("list", "record?id=7", "dialog?id=7")

        history.publish("list?deleted=7", UP_TO_RECORD)

        assertEquals(1, history.currentIndex)
        assertEquals(listOf("list", "list?deleted=7", "dialog?id=7"), history.entries)
        assertEquals(listOf(Change(Step.REPLACE, "list?deleted=7")), history.changes)
    }

    @Test
    fun theEntriesBeforeAnotherPlace_stay() {
        val history = opened("record?id=6", "list", "record?id=7", "dialog?id=7")

        history.publish("list", UP_TO_RECORD)

        assertEquals(1, history.currentIndex, "the record opened before the list stays")
        assertEquals("record?id=6", history.entries[0])
    }

    @Test
    fun noEntryBeforeUnderThePlace_replacesTheCurrentOneAlone() {
        val history = opened("list", "dialog?id=7")

        history.publish("other", HistoryReplace(null, setOf("record")))

        assertEquals(listOf("list", "other"), history.entries)
        assertEquals(1, history.currentIndex)
    }

    @Test
    fun aReplace_looksBackOverThe32EntriesBeforeTheCurrentOneAtMost() {
        val records = (1..33).map { "record?id=$it" }.toTypedArray()
        val history = opened("list", *records)

        history.publish("list", UP_TO_RECORD)

        assertEquals(1, history.currentIndex, "the list is 33 entries back: the earliest of the 32 takes the address")
        assertEquals(listOf("list", "list", "record?id=2"), history.entries.take(3))
        assertEquals(listOf(Change(Step.REPLACE, "list")), history.changes)
    }

    @Test
    fun theEntryBeforeThe31CoveredOnes_isTheLastOfThe32_andIsSteppedBackOnto() {
        val records = (1..32).map { "record?id=$it" }.toTypedArray()
        val history = opened("list", *records)

        history.publish("list", UP_TO_RECORD)

        assertEquals(0, history.currentIndex)
        assertEquals(listOf(Change(Step.BACK, "list")), history.changes)
    }
}
