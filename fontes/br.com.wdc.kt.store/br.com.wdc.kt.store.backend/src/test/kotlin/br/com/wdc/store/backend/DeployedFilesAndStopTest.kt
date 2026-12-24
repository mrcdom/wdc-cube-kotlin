package br.com.wdc.store.backend

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A deployed context serves only the files inside its own directory, and the backend's parts stop one by one, in
 * order, whatever happens to one of them.
 */
class DeployedFilesAndStopTest {

    private val deployment: File = Files.createTempDirectory("deployment").toFile()

    @AfterTest
    fun cleanUp() {
        deployment.deleteRecursively()
    }

    private fun fileIn(directory: String, name: String): File =
        File(deployment, directory).also { it.mkdirs() }.resolve(name).also { it.writeText(name) }

    @Test
    fun aFileOfTheContext_isServed_alsoFromADirectoryInsideIt() {
        val index = fileIn(directory = "native", name = "index.html")
        val script = fileIn(directory = "native/js", name = "app.js")
        val context = File(deployment, "native")

        assertEquals(index.canonicalFile, deployedFile(contextBaseDir = context, requestedPath = "index.html"))
        assertEquals(script.canonicalFile, deployedFile(contextBaseDir = context, requestedPath = "js/app.js"))
    }

    @Test
    fun whatIsNotAFileOfTheContext_isNotServed() {
        fileIn(directory = "native", name = "index.html")
        fileIn(directory = "native/js", name = "app.js")
        fileIn(directory = "other", name = "secret.txt")
        val context = File(deployment, "native")

        assertNull(deployedFile(contextBaseDir = context, requestedPath = "missing.js"))
        assertNull(deployedFile(contextBaseDir = context, requestedPath = "js"), "a directory is no file")
        assertNull(deployedFile(contextBaseDir = context, requestedPath = "../other/secret.txt"))
    }

    @Test
    fun aDirectoryWhoseNameStartsLikeTheContexts_isNotInsideIt() {
        fileIn(directory = "native", name = "index.html")
        fileIn(directory = "native-old", name = "secret.txt")
        val context = File(deployment, "native")

        assertNull(deployedFile(contextBaseDir = context, requestedPath = "../native-old/secret.txt"))
    }

    @Test
    fun everyPart_isStoppedInOrder_whateverHappensToOneOfThem() {
        val stopped = mutableListOf<String>()

        stopEach(
            "first" to { stopped += "first" },
            "second" to {
                stopped += "second"
                throw IllegalStateException("the second one cannot stop")
            },
            "third" to { stopped += "third" },
        )

        assertEquals(listOf("first", "second", "third"), stopped)
    }

    @Test
    fun aPrecompressedFile_addsAcceptEncodingToVary_keepingOrigin() {
        assertEquals("Origin, Accept-Encoding", varyAlso("Origin", "Accept-Encoding"))
        assertEquals("Accept-Encoding", varyAlso(null, "Accept-Encoding"))
        assertEquals("Origin, accept-encoding", varyAlso("Origin, accept-encoding", "Accept-Encoding"))
    }
}
