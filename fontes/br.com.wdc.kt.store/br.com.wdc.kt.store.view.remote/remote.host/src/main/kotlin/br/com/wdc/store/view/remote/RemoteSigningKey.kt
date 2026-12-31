package br.com.wdc.store.view.remote

import br.com.wdc.framework.cube.remote.RemoteSigningKey as FrameworkSigningKey

/**
 * The key that signs the Store's remote view session ids and addresses: the framework's ([FrameworkSigningKey]) under
 * the Store's label, derived from the JWT secret.
 */
internal object RemoteSigningKey {

    private const val LABEL = "wdc-store/remote-session-ids/v1"

    /**
     * 32 bytes, the same for the same [jwtSecret].
     *
     * @throws IllegalStateException without a secret: the remote host's signing key derives from it
     */
    fun from(jwtSecret: String?): ByteArray = try {
        FrameworkSigningKey.from(jwtSecret, LABEL)
    } catch (missing: IllegalStateException) {
        throw IllegalStateException("The remote host needs security.jwt.secret: its signing key derives from it", missing)
    }
}
