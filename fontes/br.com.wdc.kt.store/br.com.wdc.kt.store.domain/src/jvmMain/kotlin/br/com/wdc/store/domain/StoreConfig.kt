package br.com.wdc.store.domain

import br.com.wdc.framework.domain.config.AppConfig
import br.com.wdc.framework.domain.config.WorkDir
import java.nio.file.Path

/**
 * Where the WDC Store's backend finds everything it uses: the framework's [WorkDir], given by `--workdir=<folder>` or
 * the [WORKDIR_ENV] variable, and the Store's settings read from its configuration. In development the work directory
 * is `fontes/work`. Code refers to the folders through this object, never to a fixed `work/...` path.
 */
object StoreConfig {

    /** The argument that gives the work directory: `--workdir=<folder>`. */
    const val WORKDIR_ARG = WorkDir.ARG

    /** The environment variable that gives the work directory, when the argument is absent. */
    const val WORKDIR_ENV = "STORE_WORKDIR"

    private var dir: WorkDir? = null

    /** The configuration loaded from the work directory ([Internals.load]). */
    var config: AppConfig? = null
        private set

    val workDir: Path? get() = dir?.dir
    val configDir: Path? get() = dir?.configDir
    val dataDir: Path? get() = dir?.dataDir
    val logDir: Path? get() = dir?.logDir
    val tmpDir: Path? get() = dir?.tmpDir
    val deploymentDir: Path? get() = dir?.deploymentDir

    var jwtSecret: String? = null
        private set

    var refreshTokenTtlDays: Int = 7
        private set

    /** Requests to `/api/auth` (challenge, login, resume, refresh) per client address and minute; `0` turns the limit off. */
    var authRequestsPerMinute: Int = 60
        private set

    /**
     * The work directory given by [args] ([WORKDIR_ARG]) or, without it, by [env] ([WORKDIR_ENV]).
     *
     * @throws IllegalStateException when neither gives one, or the folder does not exist
     */
    fun resolveWorkDir(args: Array<String>, env: Map<String, String>): Path = WorkDir.of(args, env, WORKDIR_ENV).dir

    /** The arguments without [WORKDIR_ARG]: what the host reads itself (the port, for the backend). */
    fun withoutWorkDir(args: Array<String>): Array<String> = WorkDir.withoutArg(args)

    object Internals {

        /** Points every folder at the subfolders of [dir], without reading any configuration. */
        fun setWorkDir(dir: Path) { StoreConfig.dir = WorkDir.at(dir) }
        fun setJwtSecret(secret: String?) { StoreConfig.jwtSecret = secret }
        /** Refuses a life of less than a day: a refresh token that does not outlive its access token renews nothing. */
        fun setRefreshTokenTtlDays(days: Int) {
            check(days >= 1) { "security.refresh.token.ttl.days must be at least 1, not $days" }
            StoreConfig.refreshTokenTtlDays = days
        }
        fun setAuthRequestsPerMinute(limit: Int) { StoreConfig.authRequestsPerMinute = limit }

        /**
         * Loads `config/application.toml` of [dir] and points every folder at it; `data/`, `log/` and `tmp/` are
         * created when missing ([WorkDir.load]).
         */
        fun load(dir: Path): AppConfig {
            setWorkDir(dir)
            val loaded = StoreConfig.dir!!.load()
            StoreConfig.config = loaded
            setJwtSecret(loaded.get("security.jwt.secret"))
            setAuthRequestsPerMinute(loaded.getInt("security.auth.requestsPerMinute", 60))
            setRefreshTokenTtlDays(loaded.getInt("security.refresh.token.ttl.days", 7))
            return loaded
        }
    }
}
