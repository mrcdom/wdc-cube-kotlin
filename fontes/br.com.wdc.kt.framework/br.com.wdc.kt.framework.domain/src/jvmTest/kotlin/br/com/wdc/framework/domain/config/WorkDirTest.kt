package br.com.wdc.framework.domain.config

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The work directory is given from outside, and all the runtime folders come from it. */
class WorkDirTest {

    private val none: (String) -> String? = { null }

    @Test
    fun comesFromTheArgument() {
        val work = Files.createTempDirectory("work").toRealPath()
        val workDir = WorkDir.of(arrayOf("9090", "--workdir=$work"), none, "APP_WORKDIR")
        assertEquals(work, workDir.dir.toRealPath())
        assertEquals(listOf("9090"), WorkDir.withoutArg(arrayOf("9090", "--workdir=$work")))
    }

    @Test
    fun fallsBackToTheVariableTheApplicationNames_andTheArgumentWins() {
        val fromEnvironment = Files.createTempDirectory("work-env").toRealPath()
        val fromArgument = Files.createTempDirectory("work-arg").toRealPath()
        val environment: (String) -> String? = { if (it == "APP_WORKDIR") fromEnvironment.toString() else null }

        assertEquals(fromEnvironment, WorkDir.of(emptyArray(), environment, "APP_WORKDIR").dir.toRealPath())
        assertEquals(
            fromArgument,
            WorkDir.of(arrayOf("--workdir=$fromArgument"), environment, "APP_WORKDIR").dir.toRealPath(),
        )
    }

    @Test
    fun isMandatory_andTheErrorSaysHowToGiveIt() {
        for (args in listOf(emptyArray(), arrayOf("8080"), arrayOf("--workdir="))) {
            val e = assertFailsWith<IllegalStateException> { WorkDir.of(args, none, "APP_WORKDIR") }
            assertTrue("--workdir=" in e.message!! && "APP_WORKDIR" in e.message!!, e.message)
        }
    }

    @Test
    fun mustExist() {
        val missing = Files.createTempDirectory("work").resolve("missing")
        val e = assertFailsWith<IllegalStateException> { WorkDir.of(arrayOf("--workdir=$missing"), none, "APP_WORKDIR") }
        assertTrue("does not exist" in e.message!!, e.message)
        assertTrue(Files.notExists(missing))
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

    @Test
    fun load_readsTheConfiguration_andMakesTheFoldersAHostWritesIn() {
        val work = Files.createTempDirectory("work")
        val workDir = WorkDir.at(work)
        // without the file, a host does not start
        assertFailsWith<IllegalStateException> { workDir.load() }

        Files.createDirectories(workDir.configDir)
        Files.writeString(workDir.configDir.resolve(WorkDir.CONFIG_FILE), "[server]\nport = 9123\n")
        val config = workDir.load()
        assertEquals(9123, config.getInt("server.port", 8080))
        assertEquals(workDir.configDir.resolve(WorkDir.CONFIG_FILE), config.file)
        for (made in listOf(workDir.dataDir, workDir.logDir, workDir.tmpDir)) {
            assertTrue(Files.isDirectory(made), "$made was not made")
        }
    }
}
