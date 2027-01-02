package br.com.wdc.framework.cube.remote.bridge

import kotlinx.browser.window
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.promise
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.fail

/**
 * The page's address in the browser's history (ADR 0144), in the browser the tests run in: its `history.go` moves on
 * a later task, and a move between two entries of the same address brings `popstate` and no `hashchange`. Each
 * `popstate` goes to [BrowserHistory.landed], as the bridge's listener of the Back and Forward does.
 */
@OptIn(DelicateCoroutinesApi::class)
class BrowserHistoryTest {

    /** A first entry at `#first` that keeps no trail, then each of [next] as a new entry. */
    private fun opened(first: String, vararg next: String) {
        if (!listening) {
            window.addEventListener("popstate", { BrowserHistory.landed() })
            listening = true
        }
        BrowserHistory.reset()
        window.history.pushState(null, "", "#$first")
        for (uri in next) BrowserHistory.showAddress(uri, false, null)
    }

    /** Until the step back on its way has landed. */
    private suspend fun landing() {
        repeat(100) {
            if (!BrowserHistory.steppingBack) return
            delay(20)
        }
        fail("the step back did not land; the page is at ${window.location.hash}")
    }

    /** Moves [delta] entries and waits until the location shows it. */
    private suspend fun move(delta: Int) {
        val from = window.location.hash
        window.history.go(delta)
        repeat(100) {
            if (window.location.hash != from) return
            delay(20)
        }
    }

    @Test
    fun aStepBackThatLandsOnAnEntryOfTheSameAddress_stillWritesTheAddressThere(): Promise<Unit> = GlobalScope.promise {
        opened("list", "record?id=7", "page?id=7", "record?id=7")

        BrowserHistory.showAddress("other", true, setOf("record", "page"))
        landing()

        assertEquals("#other", window.location.hash)
        move(-1)
        assertEquals("#list", window.location.hash, "Back goes before the record")
        assertFalse(BrowserHistory.steppingBack)
    }

    @Test
    fun anAddressThatComesWhileAStepBackIsOnItsWay_isWrittenWhereItLands(): Promise<Unit> = GlobalScope.promise {
        opened("list", "record?id=7", "dialog?id=7")

        BrowserHistory.showAddress("list?deleted=7", true, setOf("record", "dialog"))
        BrowserHistory.showAddress("list?deleted=7&shown=1", true, null)
        assertEquals("#dialog?id=7", window.location.hash, "the browser has not moved yet")
        landing()

        assertEquals("#list?deleted=7&shown=1", window.location.hash)
        move(1)
        assertEquals("#dialog?id=7", window.location.hash, "the entry left keeps its address")
    }

    @Test
    fun aSecondMarkedAddressWhileAStepBackIsOnItsWay_startsNoOtherStepBack(): Promise<Unit> = GlobalScope.promise {
        opened("list", "record?id=7", "page?id=7", "dialog?id=7")
        val under = setOf("record", "page", "dialog")

        BrowserHistory.showAddress("list", true, under)
        BrowserHistory.showAddress("list?deleted=7", true, under)
        landing()

        assertEquals("#list?deleted=7", window.location.hash)
        move(1)
        assertEquals("#record?id=7", window.location.hash, "one step back of three entries, not two of them")
    }

    @Test
    fun uriReplaceUnder_isReadOnlyAsAListOfNames() {
        assertEquals(setOf("record", "dialog"), BrowserHistory.placesUnder(js("['record', 7, null, 'dialog']")))
        assertEquals(emptySet(), BrowserHistory.placesUnder("record"))
        assertEquals(emptySet(), BrowserHistory.placesUnder(7))
        assertEquals(emptySet(), BrowserHistory.placesUnder(js("({ length: 1, 0: 'record' })")))
        assertEquals(emptySet(), BrowserHistory.placesUnder(undefined))
    }
}

/** Whether the tests' `popstate` listener is installed: once for the page the tests run in. */
private var listening = false
