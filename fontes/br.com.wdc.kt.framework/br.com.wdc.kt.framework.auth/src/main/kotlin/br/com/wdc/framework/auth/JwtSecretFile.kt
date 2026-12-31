package br.com.wdc.framework.auth

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.config.AppConfig
import java.io.IOException
import java.io.UncheckedIOException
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
 * A host's `security.jwt.secret`: the one configured; when there is none, the work directory's own, kept in
 * `config/`[FILE_NAME], which git ignores — made on the first start: [SECRET_BYTES] bytes from [SecureRandom], in
 * Base64. The next starts read it there, so the sessions and tokens made before go on being accepted.
 *
 * A secret made here is this instance's alone: the instances that accept each other's tokens must all have the same
 * one configured. A key the file holds follows the rule of a configured one ([JwtSecretRule]).
 */
object JwtSecretFile {

    private val LOG = Log.getLogger("JwtSecretFile")

    /** The size of a made secret, in bytes. */
    const val SECRET_BYTES = 48

    /** The file of the configuration folder that keeps the work directory's own secret. */
    const val FILE_NAME = "jwt.secret"

    private val RANDOM = SecureRandom()

    /**
     * The configured `security.jwt.secret`, trimmed; when it is absent or blank, the work directory's own
     * ([ofConfigFolder] of the folder [config] was read from).
     *
     * @throws IllegalStateException when the configuration was read from no file, or the key the file holds breaks
     * the rule
     * @throws UncheckedIOException when the secret cannot be kept: one that would not survive the restart is not used
     */
    fun ensure(config: AppConfig): String {
        val configured = config.get("security.jwt.secret")
        if (!configured.isNullOrBlank()) return configured.trim()
        val file = checkNotNull(config.file) { "No security.jwt.secret, and the configuration was read from no file" }
        return ofConfigFolder(file.parent)
    }

    /**
     * The secret [configDir]/[FILE_NAME] holds; when there is no such file, a new one written there — on disk before it
     * is used, readable by its owner only where the file system has POSIX permissions. The file appears at once, whole,
     * and only if there was none: two starts at once keep the one written first.
     *
     * @throws IllegalStateException when the name is taken by something that is not a file, or its key breaks the rule
     * @throws UncheckedIOException when the file cannot be read or written
     */
    fun ofConfigFolder(configDir: Path): String {
        val file = configDir.resolve(FILE_NAME)
        try {
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return read(file)
            val secret = newSecret()
            // named after the file, so the ignore rule that keeps it out of version control keeps this one out too
            val temp = Files.createTempFile(configDir, "$FILE_NAME.", ".tmp")
            try {
                try {
                    Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------"))
                } catch (_: UnsupportedOperationException) {
                    // a file system without POSIX permissions keeps the folder's
                }
                FileChannel.open(temp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { channel ->
                    channel.write(ByteBuffer.wrap((secret + "\n").toByteArray(StandardCharsets.UTF_8)))
                    channel.force(true)
                }
                try {
                    // a link fails when the name is taken, where a move would replace a file another start just wrote
                    Files.createLink(file, temp)
                } catch (_: FileAlreadyExistsException) {
                    return read(file)
                }
            } finally {
                Files.deleteIfExists(temp)
            }
            LOG.warn(
                "No security.jwt.secret was set: a new random one was made and kept in {}. Instances that accept each " +
                    "other's tokens need the same one, configured",
                file,
            )
            return secret
        } catch (e: IOException) {
            throw UncheckedIOException("No security.jwt.secret was set, and the one of $file could not be kept", e)
        }
    }

    /** A new random secret: [SECRET_BYTES] bytes, in Base64. */
    internal fun newSecret(): String = Base64.getEncoder().encodeToString(ByteArray(SECRET_BYTES).also(RANDOM::nextBytes))

    private fun read(file: Path): String {
        check(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            "$file is not a file: remove it, or set security.jwt.secret"
        }
        val secret = Files.readString(file).trim()
        JwtSecretRule.refusalOf(secret)?.let {
            throw IllegalStateException("The key in $file is refused: ${it.replace("security.jwt.secret", "it")}")
        }
        LOG.info("No security.jwt.secret: the sessions are signed with the work directory's key ({})", file)
        return secret
    }
}
