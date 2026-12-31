package br.com.wdc.store.backend

import br.com.wdc.framework.auth.JwtSecretFile
import br.com.wdc.framework.auth.JwtSecretRule
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.framework.domain.config.AppConfig
import br.com.wdc.store.view.remote.RemoteHostBootstrap
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The backend starts only with a JWT secret that is one ([JwtSecretRule], the framework's): at least 32 bytes, and not
 * the example's text, checked before the database opens. Without any, it uses the key its work directory keeps
 * (`config/jwt.secret`), made and written on the first start without one.
 */
class BackendSecretTest {

    private val secretBefore = StoreConfig.jwtSecret
    private val workDirBefore = StoreConfig.workDir
    private val work = Files.createTempDirectory("work")
    private val configDir = Files.createDirectories(work.resolve("config"))

    init {
        StoreConfig.Internals.setWorkDir(work)
    }

    @AfterTest
    fun restoreTheSecret() {
        StoreConfig.Internals.setJwtSecret(secretBefore)
        workDirBefore?.let(StoreConfig.Internals::setWorkDir)
        work.toFile().deleteRecursively()
    }

    /** The backend's start over the work directory, with [secret] configured. */
    private fun start(secret: String?) {
        configWith(secret)
        StoreConfig.Internals.load(work)
        Defer().use { cleanUp -> BusinessContext(RemoteHostBootstrap()).configure(cleanUp) }
    }

    /** The work directory's configuration, with [secret] and the given lines after the `[security]` one. */
    private fun configWith(secret: String?, vararg moreLines: String): AppConfig {
        val lines = listOf("[security]") + listOfNotNull(secret?.let { "jwt.secret = \"$it\"" }) + moreLines
        val file = configDir.resolve("application.toml")
        Files.writeString(file, lines.joinToString("\n") + "\n")
        return AppConfig.load(file)
    }

    private fun filesOf(dir: Path): List<String> {
        if (!Files.isDirectory(dir)) return listOf()
        return Files.list(dir).use { files -> files.map { it.fileName.toString() }.sorted().toList() }
    }

    @Test
    fun theExampleConfiguration_showsTheTextTheRuleRefuses() {
        // the rule names the example's text: if the example changes, the rule has to follow
        val example = generateSequence(java.io.File("").absoluteFile) { it.parentFile }
            .map { it.resolve("work/config/application.example.toml") }
            .first { it.isFile }
        val shown = example.readLines().single { it.trimStart('#', ' ').startsWith("jwt.secret") }
        val text = shown.substringAfter('=').trim().removeSurrounding("\"")
        val refused = assertFailsWith<IllegalStateException> { JwtSecretRule.require(text) }
        assertTrue("the example's" in refused.message!!, refused.message)
    }

    @Test
    fun theBackend_doesNotStart_withASecretThatIsNone_andOpensNoDatabase() {
        val tooShort = assertFailsWith<IllegalStateException> { start("only-twenty-two-bytes!") }
        assertTrue("shorter than 32 bytes" in tooShort.cause!!.message!!, tooShort.cause!!.message)
        assertEquals(listOf(), filesOf(work.resolve("data")), "nothing written to data/")

        val example = assertFailsWith<IllegalStateException> { start("a-long-random-secret") }
        assertTrue("the example's" in example.cause!!.message!!, example.cause!!.message)
        assertEquals(listOf(), filesOf(work.resolve("data")), "nothing written to data/")
    }

    @Test
    fun withoutASecret_theWorkDirectoryMakesAKeyOnce_andKeepsIt() {
        val made = BusinessContext.jwtSecretOf(configWith(null))
        JwtSecretRule.require(made)
        val file = configDir.resolve(JwtSecretFile.FILE_NAME)
        assertEquals(made, Files.readString(file).trim(), "written to config/jwt.secret")
        if ("posix" in file.fileSystem.supportedFileAttributeViews()) {
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        }

        assertEquals(listOf("application.toml", JwtSecretFile.FILE_NAME), filesOf(configDir), "no temporary file left")

        // the next start reads it: the sessions outlive a restart
        for (none in listOf(null, "", "   ")) {
            assertEquals(made, BusinessContext.jwtSecretOf(configWith(none)), none.toString())
        }
    }

    @Test
    fun aKeyOfOneWorkDirectory_isNoOtherInstances() {
        val refused = assertFailsWith<IllegalStateException> {
            BusinessContext.jwtSecretOf(configWith(null, "[cluster]", "peers = [\"http://127.0.0.1:9999\"]"))
        }
        assertTrue("cluster.peers needs security.jwt.secret" in refused.message!!, refused.message)
        assertFalse(Files.exists(configDir.resolve(JwtSecretFile.FILE_NAME)), "no key made for a mesh")
    }

    @Test
    fun aGoodSecret_passesTheCheck_andNoKeyIsMade() {
        val secret = "0123456789abcdef0123456789abcdef"
        assertEquals(secret, BusinessContext.jwtSecretOf(configWith(secret)))
        assertFalse(Files.exists(configDir.resolve(JwtSecretFile.FILE_NAME)))
    }
}
