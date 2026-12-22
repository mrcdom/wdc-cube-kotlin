package br.com.wdc.store.backend

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64

/**
 * What `security.jwt.secret` must be for the backend to start with it.
 *
 * Everything the backend proves hangs on this one value: it signs the access tokens (HMAC-SHA256), and the keys that
 * sign the remote view's session ids and let the instances of a cluster recognise each other are derived from it. A short secret can be guessed from one captured token, off line; the text of the
 * example configuration is known to everyone who has read it. Neither is a secret, and a backend that started with one
 * would look protected without being so — so it does not start.
 */
object JwtSecretRule {

    /** The least a secret may be, in bytes of its UTF-8 text: the size of the HMAC-SHA256 key it is used as. */
    const val MIN_BYTES = 32

    /** The value shown, commented out, in `config/application.example.toml`: an example, never a secret. */
    const val EXAMPLE_VALUE = "a-long-random-secret"

    /**
     * Why [secret] is refused, or `null` when it is accepted. The text names the key and the rule, never the value:
     * it goes to the log.
     */
    fun refusalOf(secret: String): String? = when {
        secret.trim() == EXAMPLE_VALUE ->
            "security.jwt.secret is the text of the example configuration, which is no secret: set a random value of " +
                "at least $MIN_BYTES bytes (for example, the output of `openssl rand -hex 32`)"
        secret.toByteArray(StandardCharsets.UTF_8).size < MIN_BYTES ->
            "security.jwt.secret is too short: it must be at least $MIN_BYTES bytes long (for example, the output of " +
                "`openssl rand -hex 32`)"
        else -> null
    }

    /** Refuses a secret that is none ([refusalOf]): the backend does not start with it. */
    fun require(secret: String) {
        refusalOf(secret)?.let { throw IllegalStateException(it) }
    }

    /** The file of the work directory's `config/` that keeps its own key, when the configuration sets none. */
    const val FILE_NAME = "jwt.secret"

    /** A secret made now: 48 random bytes, as Base64 (64 characters). */
    fun generate(): String = Base64.getEncoder().encodeToString(ByteArray(48).also(SecureRandom()::nextBytes))

    /**
     * The key of the work directory whose configuration folder is [configDir]: read from [FILE_NAME], or, when there is
     * none, made ([generate]) and written there — on disk before it is used, readable by its owner only where the file
     * system has POSIX permissions. Answers the key, and whether it was made now. A key the file holds is refused as a
     * configured one would be ([require]).
     *
     * The file appears at once, whole, and only if there was none: two starts at once keep the one written first.
     */
    fun ofWorkDirectory(configDir: Path): Pair<String, Boolean> {
        val file = configDir.resolve(FILE_NAME)
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return read(file) to false
        val secret = generate()
        // named after the file, so the ignore rule that keeps it out of version control keeps this one out too
        val temp = Files.createTempFile(configDir, "$FILE_NAME.", ".tmp")
        try {
            runCatching { Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------")) }
            FileChannel.open(temp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { channel ->
                channel.write(ByteBuffer.wrap((secret + "\n").toByteArray(StandardCharsets.UTF_8)))
                channel.force(true)
            }
            try {
                // a link fails when the name is taken, where a move would replace a file another start just wrote
                Files.createLink(file, temp)
            } catch (_: FileAlreadyExistsException) {
                return read(file) to false
            }
        } finally {
            Files.deleteIfExists(temp)
        }
        return secret to true
    }

    private fun read(file: Path): String {
        check(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) { "$file is not a file: remove it, or set security.jwt.secret" }
        val secret = Files.readString(file).trim()
        refusalOf(secret)?.let { throw IllegalStateException("The key in $file is refused: ${it.replace("security.jwt.secret", "it")}") }
        return secret
    }
}
