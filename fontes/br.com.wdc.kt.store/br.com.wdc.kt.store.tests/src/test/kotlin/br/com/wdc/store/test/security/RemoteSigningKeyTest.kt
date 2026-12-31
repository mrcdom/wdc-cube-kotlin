package br.com.wdc.store.test.security

import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.store.view.remote.RemoteSigningKey
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Instances with the same JWT secret sign remote session ids with the same key; another secret, another key. */
class RemoteSigningKeyTest {

    @Test
    fun theSameSecret_givesTheSameKey_andAnotherSecretAnother() {
        val key = RemoteSigningKey.from("a-long-random-secret")
        assertEquals(32, key.size)
        assertContentEquals(key, RemoteSigningKey.from("a-long-random-secret"))
        assertFalse(key.contentEquals(RemoteSigningKey.from("another-long-random-secret")))
    }

    @Test
    fun aSessionIdMadeByOneInstance_isAcceptedByAnotherOfTheSameConfiguration_only() {
        // instance A makes the id the page carries
        val id = RemoteAppSecurity(RemoteSigningKey.from("the-deployment-secret")).newSessionId()

        // instance B, configured with another secret, refuses it
        assertFalse(RemoteAppSecurity(RemoteSigningKey.from("another-deployment-secret")).isSessionId(id))

        // instance B, with the same configuration as A, accepts it
        assertTrue(RemoteAppSecurity(RemoteSigningKey.from("the-deployment-secret")).isSessionId(id))
    }
}
