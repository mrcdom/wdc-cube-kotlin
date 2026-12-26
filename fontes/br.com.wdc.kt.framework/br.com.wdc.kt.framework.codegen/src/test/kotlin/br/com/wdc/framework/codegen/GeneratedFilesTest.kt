package br.com.wdc.framework.codegen

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** What a generator's files write, keep and delete, and what they tell a guard test. */
class GeneratedFilesTest {

    private fun generated(base: Path, vararg files: Pair<String, String>) =
        GeneratedFiles("./gradlew generate", base, files.associate { (path, text) -> Path.of(path) to text }, listOf(Path.of("out")))

    @Test
    fun write_writesWhatChanged_keepsTheRest_andDeletesWhatIsLeftOver(@TempDir base: Path) {
        assertEquals(GeneratedFiles.Written(2, 2, 0), generated(base, "out/a.kt" to "A", "out/sub/b.kt" to "B").write())
        val bTime = Files.getLastModifiedTime(base.resolve("out/sub/b.kt"))
        base.resolve("out/old/c.kt").also { Files.createDirectories(it.parent) }.writeText("C")

        assertEquals(GeneratedFiles.Written(2, 1, 1), generated(base, "out/a.kt" to "A2", "out/sub/b.kt" to "B").write())
        assertEquals("A2", base.resolve("out/a.kt").readText())
        assertEquals(bTime, Files.getLastModifiedTime(base.resolve("out/sub/b.kt")), "a file that did not change is not written")
        assertFalse(base.resolve("out/old").exists(), "the left-over file goes away, and its empty folder")
        assertTrue(base.resolve("out").exists(), "the owned folder stays")
    }

    @Test
    fun problems_nameWhatIsMissing_stale_orLeftOver(@TempDir base: Path) {
        generated(base, "out/a.kt" to "A", "out/b.kt" to "B").write()
        base.resolve("out/c.kt").writeText("C")
        val problems = generated(base, "out/a.kt" to "A2", "out/b.kt" to "B", "out/d.kt" to "D").problems()
        assertEquals(
            listOf(
                "out/a.kt is stale: run ./gradlew generate",
                "out/d.kt is missing: run ./gradlew generate",
                "out/c.kt is made by nothing any more: run ./gradlew generate, which deletes it",
            ),
            problems,
        )
        val refused = assertFailsWith<AssertionError> { generated(base, "out/a.kt" to "A2").assertFresh() }
        assertTrue(refused.message!!.contains("out/a.kt is stale"), refused.message)
    }

    @Test
    fun aFileOutsideTheOwnedFolders_isNeverDeleted(@TempDir base: Path) {
        base.resolve("mine.txt").writeText("mine")
        generated(base, "out/a.kt" to "A").write()
        assertTrue(base.resolve("mine.txt").exists())
        generated(base, "out/a.kt" to "A").assertFresh()
    }
}
