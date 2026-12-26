package br.com.wdc.framework.codegen

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.streams.toList

/**
 * What a generator makes: each file by its path from [base], with its content, and the folders the generator owns
 * ([roots]), where a file it does not make is left over and goes away.
 *
 * [write] writes the files that changed and deletes the ones left over; [problems] tells what is missing, stale or
 * left over, which an application's guard test checks in one line:
 * ```
 * GenerateMessages.render(config).assertFresh()
 * ```
 */
class GeneratedFiles(
    /** How to run the generator again, as the problems name it: `./gradlew :app-scripts:generateMessages`. */
    val generator: String,
    base: Path,
    files: Map<Path, String>,
    roots: List<Path> = emptyList(),
) {
    val base: Path = base.toAbsolutePath().normalize()

    /** Each file by its path from [base], in the order the generator made them. */
    val files: Map<Path, String> = LinkedHashMap(files.mapKeys { it.key.normalize() })

    /** The folders, from [base], where every file is one the generator makes. */
    val roots: List<Path> = roots.toList()

    /** What [write] did. */
    data class Written(val files: Int, val written: Int, val deleted: Int) {
        override fun toString() = "$files files, $written written, $deleted deleted"
    }

    /** Writes the files whose content changed, deletes those left over in the owned folders, and their empty folders. */
    fun write(): Written {
        var written = 0
        for ((path, content) in files) {
            val file = base.resolve(path)
            if (readOrNull(file) != content) {
                write(file, content)
                written++
            }
        }
        val leftOvers = leftOvers()
        leftOvers.forEach { Files.delete(base.resolve(it)) }
        roots.forEach { deleteEmptyFolders(base.resolve(it)) }
        return Written(files.size, written, leftOvers.size)
    }

    /** The files in the owned folders that the generator does not make, by their path from [base]. */
    fun leftOvers(): List<Path> = roots.flatMap { root ->
        val folder = base.resolve(root)
        if (!folder.isDirectory()) return@flatMap emptyList()
        Files.walk(folder).use { found ->
            found.filter { it.isRegularFile() }.map { base.relativize(it).normalize() }.filter { it !in files }.sorted().toList()
        }
    }

    /** What is missing, stale or left over on disk, one line each; empty when the files are fresh. */
    fun problems(): List<String> {
        val out = ArrayList<String>()
        for ((path, content) in files) {
            when (readOrNull(base.resolve(path))) {
                null -> out += "$path is missing: run $generator"
                content -> {}
                else -> out += "$path is stale: run $generator"
            }
        }
        leftOvers().forEach { out += "$it is made by nothing any more: run $generator, which deletes it" }
        return out
    }

    /** Fails, naming each problem, unless the files on disk are what the generator makes. */
    fun assertFresh() {
        val problems = problems()
        if (problems.isNotEmpty()) throw AssertionError(problems.joinToString("\n"))
    }

    /** The content made for the file whose path from [base] ends with [suffix]. */
    fun content(suffix: String): String =
        files.entries.firstOrNull { it.key.toString().replace('\\', '/').endsWith(suffix) }?.value
            ?: throw IllegalArgumentException("No file ends with $suffix")

    companion object {
        /** Writes [content] to [file], making its folders. */
        fun write(file: Path, content: String) {
            Files.createDirectories(file.parent)
            file.writeText(content)
        }

        private fun readOrNull(file: Path): String? = if (file.isRegularFile()) file.readText() else null

        private fun deleteEmptyFolders(root: Path) {
            if (!root.isDirectory()) return
            val folders = Files.walk(root).use { found -> found.filter { it.isDirectory() }.toList() }
            for (folder in folders.sortedDescending()) {
                if (folder == root) continue
                val empty = Files.list(folder).use { it.findAny().isEmpty }
                if (empty) Files.delete(folder)
            }
        }
    }
}
