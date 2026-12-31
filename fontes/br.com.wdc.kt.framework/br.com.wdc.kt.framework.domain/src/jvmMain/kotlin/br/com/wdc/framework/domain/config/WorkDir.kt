package br.com.wdc.framework.domain.config

import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Where a host finds everything it uses: an explicit **work directory**, given by `--workdir=<folder>` or an
 * environment variable the application names ([of]). The folder must exist; there is no default relative to the
 * process, so the same binary behaves the same wherever it is started from. Its subfolders are fixed:
 *
 * | Folder | Purpose |
 * |---|---|
 * | `config/` | the configuration ([CONFIG_FILE]) and the files a host keeps beside it (`jwt.secret`, `logback.xml`) |
 * | `data/` | the local database and other data kept between runs |
 * | `log/` | the log file and its rotations |
 * | `tmp/` | temporary files |
 * | `deployment/` | one subfolder per context of static files served (the web clients) |
 *
 * Code refers to the folders through a work directory, never to a fixed path.
 */
class WorkDir private constructor(
    /** The work directory itself, absolute and normalized. */
    val dir: Path,
) {

    val configDir: Path get() = dir.resolve("config")
    val dataDir: Path get() = dir.resolve("data")
    val logDir: Path get() = dir.resolve("log")
    val tmpDir: Path get() = dir.resolve("tmp")
    val deploymentDir: Path get() = dir.resolve("deployment")

    /**
     * Loads `config/`[CONFIG_FILE] ([AppConfig.load]), and makes `data/`, `log/` and `tmp/` when they are missing.
     *
     * @throws IllegalStateException when the configuration file does not exist
     */
    fun load(): AppConfig {
        val config = AppConfig.load(configDir.resolve(CONFIG_FILE))
        try {
            Files.createDirectories(dataDir)
            Files.createDirectories(logDir)
            Files.createDirectories(tmpDir)
        } catch (e: IOException) {
            throw UncheckedIOException(e)
        }
        return config
    }

    override fun toString(): String = dir.toString()

    override fun equals(other: Any?): Boolean = other is WorkDir && other.dir == dir

    override fun hashCode(): Int = dir.hashCode()

    companion object {

        /** The argument that gives the work directory: `--workdir=<folder>`. */
        const val ARG = "--workdir="

        /** The configuration file of `config/`. */
        const val CONFIG_FILE = "application.toml"

        /** The work directory [dir], whose folders are its fixed subfolders; nothing is read or made. */
        fun at(dir: Path): WorkDir = WorkDir(dir.toAbsolutePath().normalize())

        /**
         * The work directory given by [args] ([ARG]) or, without it, by the variable [envName] of [env].
         *
         * @throws IllegalStateException when neither gives one, or the folder does not exist
         */
        fun of(args: Array<String>, env: (String) -> String?, envName: String): WorkDir {
            val given = args.lastOrNull { it.startsWith(ARG) }?.substring(ARG.length)?.trim()?.takeIf { it.isNotEmpty() }
                ?: env(envName)?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalStateException(
                    "No work directory: start with $ARG<folder> or set $envName. It is the folder with config/, " +
                        "data/, log/, tmp/ and deployment/",
                )
            val workDir = at(Paths.get(given))
            check(Files.isDirectory(workDir.dir)) { "The work directory does not exist: ${workDir.dir}" }
            return workDir
        }

        /** [args] without [ARG]: what the host reads itself (a port). */
        fun withoutArg(args: Array<String>): List<String> = args.filterNot { it.startsWith(ARG) }
    }
}
