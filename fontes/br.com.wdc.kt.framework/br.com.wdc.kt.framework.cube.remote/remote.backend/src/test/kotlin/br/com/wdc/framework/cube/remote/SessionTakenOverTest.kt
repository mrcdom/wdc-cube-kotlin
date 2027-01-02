package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * With several instances: the registry says which sessions it made ([RemoteApplicationRegistry.onCreated]), and lets go
 * of one whose client went on elsewhere ([RemoteApplicationRegistry.releaseIdle]).
 */
class SessionTakenOverTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteHosting(TEST_SECURITY) { _, id -> TestRemoteApplication(id) }.registry()

    private val ids = mutableListOf<String>()

    @AfterTest
    fun release() = ids.forEach { registry.get(it)?.release() }

    private fun newApp(id: String) = registry.getOrCreate(id, emptyMap()).also { ids += id }

    @Test
    fun aSessionMadeHere_isTold_once() {
        val created = ArrayList<String>()
        val listening = registry.onCreated { created += it }

        newApp("told-once")
        newApp("told-once")
        listening.remove()
        newApp("not-told")

        assertEquals(listOf("told-once"), created)
    }

    @Test
    fun aSessionWithoutASocket_isReleased() {
        newApp("idle")
        assertTrue(registry.releaseIdle("idle"))
        assertNull(registry.get("idle"))
    }

    @Test
    fun aSessionWithASocket_isKept() {
        val app = newApp("connected")
        app.remote.wsSession = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {}
        }
        assertFalse(registry.releaseIdle("connected"))
        assertNotNull(registry.get("connected"))
    }

    @Test
    fun anUnknownSession_isNothingToRelease() {
        assertFalse(registry.releaseIdle("unknown"))
    }

    @Test
    fun aSessionMadeHere_isToldAsSoonAsItIsMade_andNotWhenItIsOnlyFound() {
        val created = ArrayList<String>()
        registry.onCreated { created += it }.let { listening ->
            try {
                newApp("told-at-once")
                assertEquals(listOf("told-at-once"), created)

                newApp("told-at-once")
                assertEquals(listOf("told-at-once"), created)
                    } finally {
                listening.remove()
            }
        }
    }

    @Test
    fun aSessionLetGoOfForBeingIdle_isReleased_notOnlyForgotten() {
        val app = newApp("idle-with-views")
        assertFalse(app.remote.browserView.released)

        assertTrue(registry.releaseIdle("idle-with-views"))

        assertTrue(app.remote.browserView.released)
        assertTrue(app.remote.liveViews().isEmpty(), "its views no longer hear their scopes")
    }
}

/** The transport tells the registry of each message it handled ([RemoteApplicationRegistry.messageHandled]). */
class RegistryMessagesTest {

    @Test
    fun eachMessageHandled_isToldToTheListeners_untilTheyStop() {
        val registry = RemoteHosting(TEST_SECURITY) { _, id -> TestRemoteApplication(id) }.registry()
        val told = ArrayList<Pair<Long, Boolean>>()
        val listening = registry.onMessage { nanos, failed -> told += nanos to failed }

        registry.messageHandled(nanos = 5, failed = false)
        registry.messageHandled(nanos = 7, failed = true)
        listening.remove()
        registry.messageHandled(nanos = 9, failed = false)

        assertEquals(listOf(5L to false, 7L to true), told)
    }
}
