package br.com.wdc.store.test.service

import br.com.wdc.store.domain.StoreConfig
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The hosts' explicit work directory: from the argument or the variable, never guessed. */
class StoreConfigTest {

    /** Runs the block and restores the global configuration to what it was: other tests depend on it. */
    private fun <T> preservingTheConfiguration(block: () -> T): T {
        val workDir = StoreConfig.workDir
        val jwtSecret = StoreConfig.jwtSecret
        val ttl = StoreConfig.refreshTokenTtlDays
        val perMinute = StoreConfig.authRequestsPerMinute
        try {
            return block()
        } finally {
            workDir?.let(StoreConfig.Internals::setWorkDir)
            StoreConfig.Internals.setJwtSecret(jwtSecret)
            StoreConfig.Internals.setRefreshTokenTtlDays(ttl)
            StoreConfig.Internals.setAuthRequestsPerMinute(perMinute)
        }
    }

    @Test
    fun theArgumentWins_overTheVariable() {
        val fromArg = Files.createTempDirectory("arg").toAbsolutePath().normalize()
        val fromEnv = Files.createTempDirectory("env").toAbsolutePath().normalize()
        assertEquals(
            fromArg,
            StoreConfig.resolveWorkDir(arrayOf("8080", "--workdir=$fromArg"), mapOf(StoreConfig.WORKDIR_ENV to "$fromEnv")),
        )
        assertEquals(fromEnv, StoreConfig.resolveWorkDir(arrayOf("8080"), mapOf(StoreConfig.WORKDIR_ENV to "$fromEnv")))
    }

    @Test
    fun withoutOne_orWithAFolderThatDoesNotExist_theHostDoesNotStart() {
        val none = assertFailsWith<IllegalStateException> { StoreConfig.resolveWorkDir(emptyArray(), emptyMap()) }
        assertTrue("--workdir=" in none.message!! && "STORE_WORKDIR" in none.message!!, none.message)

        val missing = Files.createTempDirectory("store-work").resolve("nowhere")
        val e = assertFailsWith<IllegalStateException> {
            StoreConfig.resolveWorkDir(arrayOf("--workdir=$missing"), emptyMap())
        }
        assertTrue("does not exist" in e.message!!, e.message)
    }

    @Test
    fun theHostReadsItsOwnArguments_withoutTheWorkDirectory() {
        assertContentEquals(arrayOf("8080"), StoreConfig.withoutWorkDir(arrayOf("--workdir=/x", "8080")))
    }

    @Test
    fun loadingReadsConfig_andMakesTheRuntimeFolders() = preservingTheConfiguration {
        val dir = Files.createTempDirectory("work").toAbsolutePath().normalize()
        Files.createDirectories(dir.resolve("config"))
        Files.writeString(dir.resolve("config/application.toml"), "[server]\nport = 9123\n")

        val config = StoreConfig.Internals.load(dir)
        assertEquals(9123, config.getInt("server.port", 0))
        assertEquals(dir.resolve("data"), StoreConfig.dataDir)
        assertEquals(dir.resolve("deployment"), StoreConfig.deploymentDir)
        assertTrue(
            Files.isDirectory(dir.resolve("data")) && Files.isDirectory(dir.resolve("log")) &&
                Files.isDirectory(dir.resolve("tmp")),
        )
        // every runtime folder is the work directory's, and the configuration is the one loaded
        val folders = mapOf("config" to StoreConfig.configDir, "log" to StoreConfig.logDir, "tmp" to StoreConfig.tmpDir)
        for ((name, folder) in folders) assertEquals(dir.resolve(name), folder, name)
        assertEquals(config, StoreConfig.config)

        val empty = Files.createTempDirectory("empty")
        val e = assertFailsWith<IllegalStateException> { StoreConfig.Internals.load(empty) }
        assertTrue("application.toml" in e.message!!, e.message)
    }

    /** A refresh token lives at least a day: one that does not outlive its access token renews nothing. */
    @Test
    fun theRefreshTokensLife_isADayAtLeast() = preservingTheConfiguration {
        assertFailsWith<IllegalStateException> { StoreConfig.Internals.setRefreshTokenTtlDays(0) }
        assertFailsWith<IllegalStateException> { StoreConfig.Internals.setRefreshTokenTtlDays(-3) }
        StoreConfig.Internals.setRefreshTokenTtlDays(30)
        assertEquals(30, StoreConfig.refreshTokenTtlDays)
    }

    @Test
    fun aListOnOneLine_isReadAsAList() = preservingTheConfiguration {
        val work = Files.createTempDirectory("store-work")
        Files.createDirectories(work.resolve("config"))
        Files.writeString(
            work.resolve("config/application.toml"),
            "[cluster]\npeers = [\"ws://store-a:8080\", \"ws://store-b:8080\"]\none = \"ws://store-c:8080\"\nnone = []\n",
        )
        val config = StoreConfig.Internals.load(work)
        assertEquals(listOf("ws://store-a:8080", "ws://store-b:8080"), config.getList("cluster.peers"))
        assertEquals(listOf("ws://store-c:8080"), config.getList("cluster.one"))
        assertEquals(emptyList(), config.getList("cluster.none"))
        assertEquals(emptyList(), config.getList("cluster.missing"))
    }
}
