package br.com.wdc.framework.cube

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The files the user chose, as a local view keeps them: the presenter reads what it wants of each, up to the most it
 * takes; and a download a scope offers is taken out of its field once it is fetched.
 */
class ClientFilesTest {

    private class App : CubeApplication()

    private class FileScope : Scope() {
        var download: Download? by downloadProp()
    }

    private fun bytes(text: String) = text.encodeToByteArray()

    @Test
    fun aKeptFile_isReadWhole_thenForgotten() = runTest {
        val app = App()
        val file = app.keepClientFile("a.txt", "text/plain", 5) { bytes("hello") }

        assertEquals("a.txt", file.name)
        assertContentEquals(bytes("he"), app.clientFileHead(file, 2)())
        assertContentEquals(bytes("hello"), app.clientFile(file, 8)())
        val again = assertFailsWith<ClientFileException> { app.clientFile(file, 8)() }
        assertEquals(ClientFileException.Reason.GONE, again.reason)
    }

    @Test
    fun aFileLargerThanTheMost_isRefused_evenWhenItsSizeWasTold() = runTest {
        val app = App()
        val told = app.keepClientFile("big.txt", "text/plain", 9) { bytes("123456789") }
        assertEquals(ClientFileException.Reason.TOO_LARGE, assertFailsWith<ClientFileException> { app.clientFile(told, 8)() }.reason)

        val lied = app.keepClientFile("small.txt", "text/plain", 3) { bytes("123456789") }
        assertEquals(ClientFileException.Reason.TOO_LARGE, assertFailsWith<ClientFileException> { app.clientFile(lied, 8)() }.reason)
    }

    @Test
    fun aFileThatCannotBeRead_isUnreadable() = runTest {
        val app = App()
        val file = app.keepClientFile("a.txt", "text/plain", 5) { throw IllegalStateException("the disk is gone") }
        assertEquals(ClientFileException.Reason.UNREADABLE, assertFailsWith<ClientFileException> { app.clientFile(file, 8)() }.reason)
    }

    @Test
    fun aFile_isNotWaitedFor_inTheTurnOfTheActions() = runTest {
        val app = App()
        val file = app.keepClientFile("a.txt", "text/plain", 5) { bytes("hello") }
        val read = app.clientFile(file, 8)
        assertFailsWith<IllegalStateException> { app.runAction { read() } }
    }

    @Test
    fun theChosenFiles_areReadFromTheFormData() {
        val files = FormParam.files("p.files").read(
            mapOf(
                "p.files" to listOf(
                    mapOf("id" to "f1", "name" to "a.png", "size" to 5.0, "type" to "image/png"),
                    mapOf("id" to "f2", "name" to "b.txt", "size" to 3.0),
                ),
            ),
        )
        assertEquals(listOf(ChosenFile("f1", "a.png", 5, "image/png"), ChosenFile("f2", "b.txt", 3, "")), files)
        assertTrue(files[0].isOfType("image/*"))
        assertFalse(files[1].isOfType("image/*"))
    }

    @Test
    fun chosenFilesThatAreNot_areTheClientsMistake() {
        val files = FormParam.files("p.files")
        for (value in listOf<Any>(
            "a.txt",
            listOf(mapOf("name" to "a.txt", "size" to 1.0)),
            listOf(mapOf("id" to "f1", "name" to "a.txt", "size" to -1.0)),
            listOf(mapOf("id" to "f1", "name" to "a.txt", "size" to "big")),
            List(FormParam.MAX_FILES + 1) { mapOf("id" to "f$it", "name" to "a", "size" to 1.0) },
        )) {
            assertFailsWith<ClientInputException>(value.toString().take(60)) { files.read(mapOf("p.files" to value)) }
        }
        val one = FormParam.file("p.file")
        val two = listOf(mapOf("id" to "f1", "name" to "a", "size" to 1.0), mapOf("id" to "f2", "name" to "b", "size" to 1.0))
        assertFailsWith<ClientInputException> { one.read(mapOf("p.file" to two)) }
    }

    @Test
    fun aDownload_isTakenOutOfItsField_onceFetched_butNotOneThatReplacedIt() = runTest {
        val scope = FileScope()
        val first = Download.of("a.txt", "text/plain", bytes("a"))
        scope.download = first
        first.fetched()
        assertNull(scope.download)

        val second = Download.of("b.txt", "text/plain", bytes("b"))
        val third = Download.of("c.txt", "text/plain", bytes("c"))
        scope.download = second
        scope.download = third
        second.fetched()
        assertSame(third, scope.download)
        assertContentEquals(bytes("c"), third.content())
        assertTrue(third.inline().isInline)
    }
}
