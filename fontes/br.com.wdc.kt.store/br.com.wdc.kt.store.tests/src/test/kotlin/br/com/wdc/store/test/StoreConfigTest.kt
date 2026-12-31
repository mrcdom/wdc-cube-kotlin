package br.com.wdc.store.test

import br.com.wdc.store.domain.StoreConfig
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Store's folders are its work directory's ([br.com.wdc.framework.domain.config.WorkDir]), and its settings come from it. */
class StoreConfigTest {

    /** Runs the block and restores the global configuration to what it was: other tests depend on it. */
    private fun <T> preservingTheConfiguration(block: () -> T): T {
        val workDir = StoreConfig.workDir
        val jwtSecret = StoreConfig.jwtSecret
        val ttl = StoreConfig.refreshTokenTtlDays
        try {
            return block()
        } finally {
            StoreConfig.Internals.setWorkDir(workDir)
            StoreConfig.Internals.setJwtSecret(jwtSecret)
            StoreConfig.Internals.setRefreshTokenTtlDays(ttl)
        }
    }

    @Test
    fun theWorkDirectory_comesFromTheArgumentOrTheStoresVariable() {
        val work = Files.createTempDirectory("store-work").toRealPath()
        assertEquals(work, StoreConfig.resolveWorkDir(emptyArray()) { if (it == "STORE_WORKDIR") "$work" else null }.dir.toRealPath())
        val refused = assertFailsWith<IllegalStateException> { StoreConfig.resolveWorkDir(emptyArray()) { null } }
        assertTrue("STORE_WORKDIR" in refused.message!!, refused.message)
    }

    @Test
    fun everyRuntimeFolder_isTheWorkDirectorys_andTheOnesItWritesInAreMade() = preservingTheConfiguration {
        val work = Files.createTempDirectory("store-work").toRealPath()
        StoreConfig.Internals.setWorkDir(work)
        val folders = mapOf(
            "config" to StoreConfig.configDir, "data" to StoreConfig.dataDir, "log" to StoreConfig.logDir,
            "tmp" to StoreConfig.tmpDir, "deployment" to StoreConfig.deploymentDir,
        )
        for ((name, folder) in folders) assertEquals(work.resolve(name), folder, name)

        Files.createDirectories(work.resolve("config"))
        Files.writeString(work.resolve("config/application.toml"), "")
        StoreConfig.Internals.loadConfig()
        for (name in listOf("data", "log", "tmp")) assertTrue(Files.isDirectory(work.resolve(name)), "$name was not made")
    }

    @Test
    fun configuration_isReadFromConfigInTheWorkDirectory() = preservingTheConfiguration {
        val work = Files.createTempDirectory("store-work")
        StoreConfig.Internals.setWorkDir(work)
        StoreConfig.Internals.setJwtSecret(null)

        // without the file, the backend does not start
        assertFailsWith<IllegalStateException> { StoreConfig.Internals.loadConfig() }
        assertNull(StoreConfig.jwtSecret)

        Files.createDirectories(work.resolve("config"))
        Files.writeString(work.resolve("config/application.toml"), "[server]\nport = 9123\n\n[security]\njwt.secret = \" abc \"\n")
        val config = StoreConfig.Internals.loadConfig()
        assertEquals(9123, config.getInt("server.port", 8080))
        assertEquals("abc", StoreConfig.jwtSecret, "trimmed")
    }

    @Test
    fun aListOnOneLine_isReadAsAList() = preservingTheConfiguration {
        val work = Files.createTempDirectory("store-work")
        StoreConfig.Internals.setWorkDir(work)
        Files.createDirectories(work.resolve("config"))
        Files.writeString(
            work.resolve("config/application.toml"),
            "[cluster]\npeers = [\"ws://store-a:8080\", \"ws://store-b:8080\"]\none = \"ws://store-c:8080\"\nnone = []\n",
        )
        val config = StoreConfig.Internals.loadConfig()
        assertEquals(listOf("ws://store-a:8080", "ws://store-b:8080"), config.getList("cluster.peers"))
        assertEquals(listOf("ws://store-c:8080"), config.getList("cluster.one"))
        assertEquals(emptyList(), config.getList("cluster.none"))
        assertEquals(emptyList(), config.getList("cluster.missing"))
    }

    /** A refresh token lives at least a day: one that does not outlive its access token renews nothing. */
    @Test
    fun theRefreshTokensLife_isADayAtLeast() = preservingTheConfiguration {
        assertFailsWith<IllegalStateException> { StoreConfig.Internals.setRefreshTokenTtlDays(0) }
        assertFailsWith<IllegalStateException> { StoreConfig.Internals.setRefreshTokenTtlDays(-3) }
        StoreConfig.Internals.setRefreshTokenTtlDays(30)
        assertEquals(30, StoreConfig.refreshTokenTtlDays)
    }
}
