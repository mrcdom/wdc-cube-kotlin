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

    /** The environment variable that gives the work directory, when the argument is absent. */
    const val WORKDIR_ENV = "STORE_WORKDIR"

    private var dir: WorkDir? = null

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
     * The work directory given by [args] (`--workdir=<folder>`) or, without it, by [env]'s [WORKDIR_ENV].
     *
     * @throws IllegalStateException when neither gives one, or the folder does not exist
     */
    fun resolveWorkDir(args: Array<String>, env: (String) -> String? = System::getenv): WorkDir =
        WorkDir.of(args, env, WORKDIR_ENV)

    object Internals {

        /** Points every folder at the subfolders of [dir] (none for `null`), without reading any configuration or making a folder. */
        fun setWorkDir(dir: Path?) { StoreConfig.dir = dir?.let(WorkDir::at) }
        fun setJwtSecret(secret: String?) { StoreConfig.jwtSecret = secret }
        /** Refuses a life of less than a day: a refresh token that does not outlive its access token renews nothing. */
        fun setRefreshTokenTtlDays(days: Int) {
            check(days >= 1) { "security.refresh.token.ttl.days must be at least 1, not $days" }
            StoreConfig.refreshTokenTtlDays = days
        }
        fun setAuthRequestsPerMinute(limit: Int) { StoreConfig.authRequestsPerMinute = limit }

        /**
         * Loads `config/application.toml` of the work directory already set ([WorkDir.load], which makes `data/`,
         * `log/` and `tmp/` when they are missing), and takes the Store's settings from it.
         */
        fun loadConfig(): AppConfig {
            val dir = StoreConfig.dir ?: throw IllegalStateException("Work directory not given")
            val config = dir.load()
            // trimmed, as the generated key file is read: spaces around it are not part of the secret
            setJwtSecret(config.get("security.jwt.secret")?.trim())
            setRefreshTokenTtlDays(config.getInt("security.refresh.token.ttl.days", 7))
            setAuthRequestsPerMinute(config.getInt("security.auth.requestsPerMinute", 60))
            return config
        }
    }
}
