package br.com.wdc.framework.domain.config

import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Where a host finds everything it uses: an explicit **work directory**, given by `--workdir=<folder>` or an
 * environment variable the application names ([of]). The folder must exist; there is no default relative to the
 * process, so the same binary behaves the same wherever it is started from. Its subfolders are fixed:
 *
 * | Folder | Purpose |
 * |---|---|
 * | `config/` | [CONFIG_FILE], `application.local.toml` over it, and the files a host keeps there (`jwt.secret`, `logback.xml`) |
 * | `data/` | the local database and other data kept between runs |
 * | `log/` | the log files |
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
     * Loads `config/`[CONFIG_FILE], with `application.local.toml` over it ([AppConfig.load]), and makes `data/`,
     * `log/` and `tmp/` when they are missing.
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
        fun of(args: Array<String>, env: Map<String, String>, envName: String): WorkDir {
            var given: String? = null
            for (arg in args) {
                if (arg.startsWith(ARG)) {
                    given = arg.substring(ARG.length)
                }
            }
            if (given.isNullOrBlank()) {
                given = env[envName]
            }
            if (given.isNullOrBlank()) {
                throw IllegalStateException("No work directory: start with $ARG<folder> or set $envName")
            }
            val workDir = at(Path.of(given))
            if (!Files.isDirectory(workDir.dir)) {
                throw IllegalStateException("The work directory does not exist: ${workDir.dir}")
            }
            return workDir
        }

        /** [args] without [ARG]: what the host reads itself (a port). */
        fun withoutArg(args: Array<String>): Array<String> = args.filterNot { it.startsWith(ARG) }.toTypedArray()
    }
}
