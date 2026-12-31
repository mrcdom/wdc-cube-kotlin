package br.com.wdc.framework.auth

import br.com.wdc.framework.domain.config.AppConfig
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The JWT secret generated on the first start: kept in a file of its own, found there by the next starts; a configured
 * one wins, and nothing is written.
 */
class JwtSecretFileTest {

    private lateinit var folder: Path

    private lateinit var configDir: Path

    private lateinit var applicationToml: Path

    private lateinit var secretFile: Path

    @BeforeTest
    fun setUp() {
        folder = Files.createTempDirectory("jwt-secret-file")
        configDir = Files.createDirectories(folder.resolve("config"))
        applicationToml = configDir.resolve("application.toml")
        Files.writeString(applicationToml, "[server]\nport = 8080\n")
        secretFile = configDir.resolve(JwtSecretFile.FILE_NAME)
    }

    @AfterTest
    fun removeTheFolder() {
        folder.toFile().deleteRecursively()
    }

    @Test
    fun withNoSecret_aStrongOneIsGenerated_keptForItsOwnerOnly_andTheNextStartsReadIt() {
        val secret = start()
        assertEquals(JwtSecretFile.SECRET_BYTES, Base64.getDecoder().decode(secret).size, "48 bytes")
        assertEquals(secret, Files.readString(secretFile).trim())
        if (!System.getProperty("os.name").startsWith("Windows")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(secretFile)))
        }
        Files.list(configDir).use { left ->
            assertFalse(left.anyMatch { it.fileName.toString().endsWith(".tmp") }, "no temporary file is left")
        }

        assertEquals(secret, start(), "the next start finds it")

        // a key configured empty or blank is none: the next start finds the kept one too
        for (none in listOf("[security]\njwt.secret = \"\"\n", "[security]\njwt.secret = \"   \"\n")) {
            Files.writeString(applicationToml, none)
            assertEquals(secret, start(), none)
        }
    }

    @Test
    fun aGeneratedSecret_isNewEachTime() {
        assertNotEquals(JwtSecretFile.newSecret(), JwtSecretFile.newSecret())
    }

    @Test
    fun aConfiguredSecret_wins_andNothingIsWritten() {
        Files.writeString(applicationToml, "[security]\njwt.secret = \"" + "c".repeat(40) + "\"\n")

        assertEquals("c".repeat(40), start())
        assertFalse(Files.exists(secretFile))

        // given back trimmed: spaces around it are no part of it
        Files.writeString(applicationToml, "[security]\njwt.secret = \" " + "c".repeat(40) + " \"\n")
        assertEquals("c".repeat(40), start())
        assertFalse(Files.exists(secretFile))
    }

    @Test
    fun startsAtOnce_allKeepTheSameSecret() {
        val starts = 8
        val barrier = CyclicBarrier(starts)
        val pool = Executors.newFixedThreadPool(starts)
        try {
            val answers = (0 until starts).map {
                pool.submit(Callable {
                    barrier.await()
                    JwtSecretFile.ofConfigFolder(configDir)
                })
            }
            val secrets = answers.map { it.get() }.toSet()
            assertEquals(1, secrets.size)
            assertTrue(Files.readString(secretFile).trim() in secrets)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun aFolderWhereTheFileShouldBe_stopsTheStart() {
        Files.createDirectory(secretFile)
        assertFailsWith<IllegalStateException> { start() }
    }

    @Test
    fun aKeyFileWrittenByHand_isReadAsItIs() {
        Files.writeString(secretFile, "0123456789abcdef0123456789abcdef\r\n")
        assertEquals("0123456789abcdef0123456789abcdef", JwtSecretFile.ofConfigFolder(configDir))
    }

    @Test
    fun aNameTakenByWhatIsNoFile_isRefused_notLoopedOn() {
        // a link to nothing: the name is taken, and there is no key behind it
        Files.createSymbolicLink(secretFile, configDir.resolve("nowhere"))
        val refused = assertFailsWith<IllegalStateException> { JwtSecretFile.ofConfigFolder(configDir) }
        assertTrue("is not a file" in refused.message!!, refused.message)
    }

    /** A start of the backend over the work directory: the secret it signs with. */
    private fun start(): String = JwtSecretFile.ensure(AppConfig.load(applicationToml))
}
