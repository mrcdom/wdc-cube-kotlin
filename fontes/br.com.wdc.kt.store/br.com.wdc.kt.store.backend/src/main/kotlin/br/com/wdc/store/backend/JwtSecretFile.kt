package br.com.wdc.store.backend

import br.com.wdc.framework.auth.JwtSecretRule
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
 * The key a work directory keeps for itself, `config/jwt.secret`, when the configuration sets no
 * `security.jwt.secret`: made on the first start without one and read on the next, so the sessions outlive a restart.
 * A key the file holds follows the framework's rule of a configured one ([JwtSecretRule]).
 */
object JwtSecretFile {

    /** The file of the work directory's `config/` that keeps its own key, when the configuration sets none. */
    const val FILE_NAME = "jwt.secret"

    /** A secret made now: 48 random bytes, as Base64 (64 characters). */
    fun generate(): String = Base64.getEncoder().encodeToString(ByteArray(48).also(SecureRandom()::nextBytes))

    /**
     * The key of the work directory whose configuration folder is [configDir]: read from [FILE_NAME], or, when there is
     * none, made ([generate]) and written there — on disk before it is used, readable by its owner only where the file
     * system has POSIX permissions. Answers the key, and whether it was made now. A key the file holds is refused as a
     * configured one would be ([JwtSecretRule]).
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
        JwtSecretRule.refusalOf(secret)?.let {
            throw IllegalStateException("The key in $file is refused: ${it.replace("security.jwt.secret", "it")}")
        }
        return secret
    }
}
