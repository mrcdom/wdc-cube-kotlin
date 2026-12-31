package br.com.wdc.framework.auth

import br.com.wdc.framework.domain.config.AppConfig
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Without a configured secret, a work directory keeps its own, made once and read on every start after. */
class JwtSecretFileTest {

    private val configDir = Files.createTempDirectory("config")

    @AfterTest
    fun removeTheFolder() {
        configDir.toFile().deleteRecursively()
    }

    private fun configWith(vararg securityLines: String): AppConfig {
        val file = configDir.resolve("application.toml")
        Files.writeString(file, (listOf("[security]") + securityLines).joinToString("\n"))
        return AppConfig.load(file)
    }

    @Test
    fun aConfiguredSecret_isTheSecret_andNoKeyIsMade() {
        assertEquals("0123456789abcdef0123456789abcdef", JwtSecretFile.ensure(configWith("jwt.secret = \" 0123456789abcdef0123456789abcdef \"")))
        assertFalse(Files.exists(configDir.resolve(JwtSecretFile.FILE_NAME)))
    }

    @Test
    fun withoutOne_aKeyIsMadeOnce_ownerOnly_andKeptForTheNextStarts() {
        val made = JwtSecretFile.ensure(configWith())
        assertNull(JwtSecretRule.refusalOf(made))
        val file = configDir.resolve(JwtSecretFile.FILE_NAME)
        assertEquals(made, Files.readString(file).trim(), "written to config/jwt.secret")
        if ("posix" in file.fileSystem.supportedFileAttributeViews()) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        }
        val left = Files.list(configDir).use { it.map { f -> f.fileName.toString() }.toList() }.sorted()
        assertEquals(listOf("application.toml", JwtSecretFile.FILE_NAME), left, "no temporary file left")

        for (none in listOf("", "jwt.secret = \"\"", "jwt.secret = \"   \"")) {
            assertEquals(made, JwtSecretFile.ensure(configWith(none)), "read again: the sessions outlive a restart")
        }
    }

    @Test
    fun aKeyFileWrittenByHand_isReadAsItIs() {
        Files.writeString(configDir.resolve(JwtSecretFile.FILE_NAME), "0123456789abcdef0123456789abcdef\r\n")
        assertEquals("0123456789abcdef0123456789abcdef", JwtSecretFile.ofConfigFolder(configDir))
    }

    @Test
    fun aKeyFileThatIsNoSecret_isRefused_namingTheFile() {
        val file = configDir.resolve(JwtSecretFile.FILE_NAME)
        for (none in listOf("short\n", "", JwtSecretRule.PUBLIC_TEXTS.first())) {
            Files.writeString(file, none)
            val refused = assertFailsWith<IllegalStateException> { JwtSecretFile.ofConfigFolder(configDir) }
            assertTrue(file.toString() in refused.message!!, refused.message)
        }
    }

    @Test
    fun aNameTakenByWhatIsNoFile_isRefused_notLoopedOn() {
        // a link to nothing: the name is taken, and there is no key behind it
        Files.createSymbolicLink(configDir.resolve(JwtSecretFile.FILE_NAME), configDir.resolve("nowhere"))
        val refused = assertFailsWith<IllegalStateException> { JwtSecretFile.ofConfigFolder(configDir) }
        assertTrue("is not a file" in refused.message!!, refused.message)
    }

    @Test
    fun aConfigurationMadeInTheCode_hasNoFolderToKeepAKeyIn() {
        assertFailsWith<IllegalStateException> { JwtSecretFile.ensure(AppConfig.empty()) }
    }
}
