package br.com.wdc.framework.cube.remote

import java.nio.charset.StandardCharsets
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The key that signs a remote host's session ids and addresses ([RemoteAppSecurity]), derived from a secret the
 * application already keeps: every instance with the same secret signs with the same key, so a page served by one
 * instance and its socket on another accept each other's session id. HMAC-SHA256 of a label of the application's own
 * under the secret, so this key reveals nothing about the secret, and no other key derived from it is this one.
 */
object RemoteSigningKey {

    /**
     * 32 bytes, the same for the same [secret] and [label] only.
     *
     * @throws IllegalStateException without a secret: the remote host's signing key derives from it
     */
    fun from(secret: String?, label: String): ByteArray {
        check(!secret.isNullOrBlank()) { "The remote host needs a secret: its signing key derives from it" }
        return Mac.getInstance("HmacSHA256")
            .apply { init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256")) }
            .doFinal(label.toByteArray(StandardCharsets.UTF_8))
    }
}
