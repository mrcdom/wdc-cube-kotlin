package br.com.wdc.store.view.remote

import br.com.wdc.store.presentation.presenter.open.login.structs.Subject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Which remote sessions wait for their client to come back: a signed-in user's does (a reload, a network that
 * dropped); an anonymous one holds nothing worth keeping and ends with its connection.
 */
class SessionWithoutConnectionTest {

    private val app = RemoteStoreApplication("session-without-connection-test", RemoteStoreApplication.hosting(TEST_SECURITY))

    @AfterTest
    fun release() {
        app.release()
    }

    @Test
    fun onlyTheSessionOfASignedInUser_outlivesItsConnection() {
        assertFalse(app.keepsSessionWithoutConnection(), "nobody signed in")

        app.subject = Subject().apply {
            id = 7L
            nickName = "Someone"
        }
        assertTrue(app.keepsSessionWithoutConnection())

        // signed out, or the session lost: anonymous again
        app.subject = null
        assertFalse(app.keepsSessionWithoutConnection())
    }
}
