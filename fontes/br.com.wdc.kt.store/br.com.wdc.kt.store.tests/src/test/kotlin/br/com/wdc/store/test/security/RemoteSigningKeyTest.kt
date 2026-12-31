package br.com.wdc.store.test.security

import br.com.wdc.framework.commons.net.TrustedProxies
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.view.remote.RemoteHostBootstrap
import br.com.wdc.store.view.remote.RemoteSigningKey
import io.javalin.Javalin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    @Test
    fun withoutAJwtSecret_theRemoteHostDoesNotStart() {
        val before = StoreConfig.jwtSecret
        try {
            StoreConfig.Internals.setJwtSecret(null)
            var refused: Throwable = assertFailsWith<RuntimeException> {
                Javalin.create { config -> RemoteHostBootstrap().configure(config, TrustedProxies.NONE) { false } }
            }
            while (refused !is IllegalStateException && refused.cause != null) {
                refused = refused.cause!!
            }
            assertTrue(refused.message.toString().contains("security.jwt.secret"), refused.message.toString())
        } finally {
            StoreConfig.Internals.setJwtSecret(before)
        }
    }
}
