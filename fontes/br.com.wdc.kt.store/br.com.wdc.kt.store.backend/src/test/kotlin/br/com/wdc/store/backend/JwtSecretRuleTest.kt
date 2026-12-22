package br.com.wdc.store.backend

import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.config.AppConfig
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The backend starts only with a JWT secret that is one: at least 32 bytes, and not the example's text. Without any, it
 * uses the key its work directory keeps (`config/jwt.secret`), made and written on the first start without one.
 */
class JwtSecretRuleTest {

    private val secretBefore = StoreConfig.jwtSecret
    private val configDirBefore = StoreConfig.configDir
    private val configDir = Files.createTempDirectory("config")

    init {
        StoreConfig.Internals.setConfigDir(configDir)
    }

    @AfterTest
    fun restoreTheSecret() {
        StoreConfig.Internals.setJwtSecret(secretBefore)
        StoreConfig.Internals.setConfigDir(configDirBefore)
        configDir.toFile().deleteRecursively()
    }

    /** The backend's context for a configuration with [secret] and the given `[security]` lines. */
    private fun contextWith(secret: String?, vararg securityLines: String): BusinessContext {
        val file = Files.createTempFile("application", ".toml")
        try {
            Files.writeString(file, (listOf("[security]") + securityLines).joinToString("\n"))
            StoreConfig.Internals.setJwtSecret(secret)
            return BusinessContext(AppConfig.load(file))
        } finally {
            Files.delete(file)
        }
    }

    @Test
    fun aSecretOfThirtyTwoBytesOrMore_isAccepted() {
        assertNull(JwtSecretRule.refusalOf("0123456789abcdef0123456789abcdef"))
        assertNull(JwtSecretRule.refusalOf("f".repeat(64)))
        // bytes, not characters: sixteen two-byte letters are enough
        assertNull(JwtSecretRule.refusalOf("é".repeat(16)))
    }

    @Test
    fun aShorterSecret_isRefused_namingTheKeyAndTheRule_notTheValue() {
        for (short in listOf("s3cret", "0123456789abcdef0123456789abcde", "é".repeat(15) + "x")) {
            val refusal = assertNotNull(JwtSecretRule.refusalOf(short), short)
            assertTrue("security.jwt.secret" in refusal, refusal)
            assertTrue("32 bytes" in refusal, refusal)
            assertFalse(short in refusal, "the value does not go to the log")
        }
    }

    @Test
    fun theTextOfTheExampleConfiguration_isRefused_asWhatItIs() {
        val refusal = assertNotNull(JwtSecretRule.refusalOf(JwtSecretRule.EXAMPLE_VALUE))
        assertTrue("security.jwt.secret" in refusal, refusal)
        assertTrue("example" in refusal, refusal)
        assertNotNull(JwtSecretRule.refusalOf("  ${JwtSecretRule.EXAMPLE_VALUE} "), "spaces around it change nothing")
    }

    @Test
    fun theExampleConfiguration_showsTheTextTheRuleRefuses() {
        // the rule names the example's text: if the example changes, the rule has to follow
        val example = generateSequence(java.io.File("").absoluteFile) { it.parentFile }
            .map { it.resolve("work/config/application.example.toml") }
            .first { it.isFile }
        val shown = example.readLines().single { it.trimStart('#', ' ').startsWith("jwt.secret") }
        assertEquals("\"${JwtSecretRule.EXAMPLE_VALUE}\"", shown.substringAfter('=').trim())
    }

    @Test
    fun theBackend_doesNotStart_withASecretThatIsNone() {
        val tooShort = assertFailsWith<IllegalStateException> { contextWith(secret = "only-twenty-two-bytes!").start() }
        assertTrue("at least 32 bytes" in tooShort.message!!, tooShort.message)

        val example = assertFailsWith<IllegalStateException> { contextWith(secret = JwtSecretRule.EXAMPLE_VALUE).start() }
        assertTrue("example configuration" in example.message!!, example.message)

    }

    @Test
    fun withoutASecret_theWorkDirectoryMakesAKeyOnce_andKeepsIt() {
        val first = contextWith(secret = null)
        first.requireSecret()
        val made = StoreConfig.jwtSecret!!
        assertNull(JwtSecretRule.refusalOf(made))
        val file = configDir.resolve(JwtSecretRule.FILE_NAME)
        assertEquals(made, Files.readString(file).trim(), "written to config/jwt.secret")
        if ("posix" in file.fileSystem.supportedFileAttributeViews()) {
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        }

        assertEquals(listOf(JwtSecretRule.FILE_NAME), Files.list(configDir).use { it.map { f -> f.fileName.toString() }.toList() }, "no temporary file left")

        // the next start reads it: the sessions outlive a restart
        for (none in listOf(null, "", "   ")) {
            contextWith(none).requireSecret()
            assertEquals(made, StoreConfig.jwtSecret)
        }
    }

    @Test
    fun aKeyFileWrittenByHand_isReadAsItIs() {
        Files.writeString(configDir.resolve(JwtSecretRule.FILE_NAME), "0123456789abcdef0123456789abcdef\r\n")
        contextWith(secret = null).requireSecret()
        assertEquals("0123456789abcdef0123456789abcdef", StoreConfig.jwtSecret)
    }

    @Test
    fun aKeyFileThatIsNoSecret_isRefused_namingTheFile() {
        val file = configDir.resolve(JwtSecretRule.FILE_NAME)
        for (none in listOf("short\n", "", JwtSecretRule.EXAMPLE_VALUE)) {
            Files.writeString(file, none)
            val refused = assertFailsWith<IllegalStateException> { contextWith(secret = null).requireSecret() }
            assertTrue(file.toString() in refused.message!!, refused.message)
        }
    }

    @Test
    fun aNameTakenByWhatIsNoFile_isRefused_notLoopedOn() {
        // a link to nothing: the name is taken, and there is no key behind it
        Files.createSymbolicLink(configDir.resolve(JwtSecretRule.FILE_NAME), configDir.resolve("nowhere"))
        val refused = assertFailsWith<IllegalStateException> { contextWith(secret = null).requireSecret() }
        assertTrue("is not a file" in refused.message!!, refused.message)
    }

    @Test
    fun aKeyOfOneWorkDirectory_isNoOtherInstances() {
        val refused = assertFailsWith<IllegalStateException> {
            contextWith(null, "[cluster]", "peers = [\"http://127.0.0.1:9999\"]").requireSecret()
        }
        assertTrue("cluster.peers needs security.jwt.secret" in refused.message!!, refused.message)
        assertFalse(Files.exists(configDir.resolve(JwtSecretRule.FILE_NAME)), "no key made for a mesh")
    }

    @Test
    fun aGoodSecret_passesTheCheck_andNoKeyIsMade() {
        contextWith(secret = "0123456789abcdef0123456789abcdef").requireSecret()
        assertFalse(Files.exists(configDir.resolve(JwtSecretRule.FILE_NAME)))
    }
}
