package br.com.wdc.framework.domain.config

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A work directory is given, never guessed, and its folders are its fixed subfolders. */
class WorkDirTest {

    @Test
    fun theArgument_winsOverTheVariable_andTheFoldersAreFixed() {
        val byArg = Files.createTempDirectory("by-arg")
        val byEnv = Files.createTempDirectory("by-env")

        val dir = WorkDir.of(arrayOf("8080", "--workdir=$byArg"), mapOf("APP_WORKDIR" to byEnv.toString()), "APP_WORKDIR")

        assertEquals(byArg.toRealPath(), dir.dir.toRealPath())
        assertEquals(dir.dir.resolve("config"), dir.configDir)
        assertEquals(dir.dir.resolve("deployment"), dir.deploymentDir)
        assertEquals(
            byEnv.toRealPath(),
            WorkDir.of(emptyArray(), mapOf("APP_WORKDIR" to byEnv.toString()), "APP_WORKDIR").dir.toRealPath(),
        )
        assertContentEquals(arrayOf("8080"), WorkDir.withoutArg(arrayOf("8080", "--workdir=$byArg")))
    }

    @Test
    fun noneGiven_orOneThatIsNoFolder_isRefused() {
        val none = assertFailsWith<IllegalStateException> { WorkDir.of(emptyArray(), emptyMap(), "APP_WORKDIR") }
        assertTrue("APP_WORKDIR" in none.message!!, none.message)
        val root = Files.createTempDirectory("work")
        assertFailsWith<IllegalStateException> {
            WorkDir.of(arrayOf("--workdir=$root/missing"), emptyMap(), "APP_WORKDIR")
        }

        // an argument of another kind, or one with no folder, gives none either; the message says how to give it
        for (args in listOf(arrayOf("8080"), arrayOf("--workdir="))) {
            val e = assertFailsWith<IllegalStateException> { WorkDir.of(args, emptyMap(), "APP_WORKDIR") }
            assertTrue("--workdir=" in e.message!! && "APP_WORKDIR" in e.message!!, e.message)
        }
        // a missing folder is named, and not made
        val missing = root.resolve("missing")
        val e = assertFailsWith<IllegalStateException> { WorkDir.of(arrayOf("--workdir=$missing"), emptyMap(), "APP_WORKDIR") }
        assertTrue("does not exist" in e.message!!, e.message)
        assertTrue(Files.notExists(missing))
    }

    @Test
    fun load_readsTheConfigurationWithTheLocalFileOverIt_andMakesTheFoldersKeptBetweenRuns() {
        val root = Files.createTempDirectory("work")
        // without the file, a host does not start
        assertFailsWith<IllegalStateException> { WorkDir.at(root).load() }

        Files.createDirectories(root.resolve("config"))
        Files.writeString(root.resolve("config/application.toml"), "[server]\nport = 8080\nname = \"main\"\n")
        Files.writeString(root.resolve("config/application.local.toml"), "[server]\nport = 9090\n")

        val config = WorkDir.at(root).load()

        assertEquals(9090, config.getInt("server.port", 0))
        assertEquals("main", config.get("server.name"))
        assertTrue(Files.isDirectory(root.resolve("data")))
        assertTrue(Files.isDirectory(root.resolve("log")))
        assertTrue(Files.isDirectory(root.resolve("tmp")))
        assertEquals(WorkDir.at(root).configDir.resolve(WorkDir.CONFIG_FILE), config.configFilePath)
    }

    @Test
    fun theFoldersAreItsFixedSubfolders_andAtReadsAndMakesNothing() {
        val work = Files.createTempDirectory("work").toRealPath()
        val workDir = WorkDir.at(work)
        val folders = mapOf(
            "config" to workDir.configDir, "data" to workDir.dataDir, "log" to workDir.logDir,
            "tmp" to workDir.tmpDir, "deployment" to workDir.deploymentDir,
        )
        for ((name, folder) in folders) assertEquals(work.resolve(name), folder, name)
        assertEquals(0, Files.list(work).use { it.count() }, "nothing made")
    }
}
