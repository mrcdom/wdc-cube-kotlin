package br.com.wdc.store.backend.controller

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.scripts.sgbd.DBCreate
import io.javalin.config.JavalinConfig

/**
 * Development-only endpoint to reset the database to a known clean state.
 *
 * Exposes a single HTTP endpoint:
 * - **POST** `/__dev/db-reset` — drops and recreates all tables, inserts seed data
 *
 * Only registered when `server.devMode=true` in `application.toml`. Useful for integration scenarios and automated
 * tests that need a predictable initial state.
 */
object DevDbResetController {

    private val LOG = Log.getLogger("DevDbResetController")

    fun configure(config: JavalinConfig) {
        config.routes.post("/__dev/db-reset") { ctx ->
            LOG.info("[DevDbReset] Resetting database...")
            // Connection obtained from the module's DSLContext (no global DataSource holder).
            StoreDSLContext.BEAN.get().connection { connection ->
                DBCreate()
                    .withConnection(connection)
                    .withReset()
                    .run()
            }
            LOG.info("[DevDbReset] Database reset complete")
            ctx.status(200).json(mapOf("status" to "ok"))
        }
        LOG.info("[DevDbReset] Dev DB reset endpoint active: POST /__dev/db-reset")
    }
}
