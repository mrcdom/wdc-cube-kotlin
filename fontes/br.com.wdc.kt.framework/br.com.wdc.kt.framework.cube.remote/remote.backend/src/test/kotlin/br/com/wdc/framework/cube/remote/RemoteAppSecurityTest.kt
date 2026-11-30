package br.com.wdc.framework.cube.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The host's session ids: signed, and never written to a log whole. */
class RemoteAppSecurityTest {

    @Test
    fun aSessionId_isSigned_andALogShowsOnlyTheStartOfIt() {
        val id = RemoteAppSecurity.newSessionId()
        assertTrue(RemoteAppSecurity.isSessionId(id))

        val logged = RemoteAppSecurity.logName(id)
        assertEquals(id.take(8) + "…", logged)
        assertFalse(RemoteAppSecurity.isSessionId(logged), "what a log shows does not open the session")
    }
}
