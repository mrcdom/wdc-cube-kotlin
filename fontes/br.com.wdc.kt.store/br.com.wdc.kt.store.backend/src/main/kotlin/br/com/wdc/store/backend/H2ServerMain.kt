package br.com.wdc.store.backend

import br.com.wdc.framework.domain.config.WorkDir
import br.com.wdc.store.backend.supports.SqlDataSourceSupport
import br.com.wdc.store.domain.StoreConfig
import org.h2.tools.Server
import java.nio.file.Path

object H2ServerMain {

    private const val DEFAULT_DB_NAME = "wedocode-store"

    private const val TCP_PORT = "9092"

    /** Not 8082, H2's own default: the Compose web development server runs there. */
    private const val WEB_CONSOLE_PORT = "9093"

    @JvmStatic
    fun main(args: Array<String>) {
        val dataDir = resolveDataDir(args)
        val dbFile = dataDir.resolve(DEFAULT_DB_NAME).toAbsolutePath()

        val baseDir = dataDir.toAbsolutePath().toString()

        val tcpServer = Server.createTcpServer(
            "-tcp",
            "-tcpAllowOthers",
            "-tcpPort", TCP_PORT,
            "-baseDir", baseDir
        ).start()

        val webServer = Server.createWebServer(
            "-web",
            "-webAllowOthers",
            "-webPort", WEB_CONSOLE_PORT,
            "-baseDir", baseDir
        ).start()

        println("==========================================================")
        println(" H2 Database Server started")
        println("==========================================================")
        println(" TCP Server : ${tcpServer.url}")
        println(" Web Console: ${webServer.url}")
        println()
        println(" JDBC URL   : jdbc:h2:tcp://localhost:$TCP_PORT/file:$dbFile")
        // the file was created with what the backend connects with: its configuration, or these defaults
        println(" User       : database.username of the backend's configuration (default: ${SqlDataSourceSupport.DEFAULT_USERNAME})")
        println(" Password   : database.password of the backend's configuration (default: ${SqlDataSourceSupport.DEFAULT_PASSWORD})")
        println("==========================================================")
        println(" Press Ctrl+C to stop.")
        println("==========================================================")

        Runtime.getRuntime().addShutdownHook(Thread {
            tcpServer.stop()
            webServer.stop()
            println("H2 servers stopped.")
        })

        Thread.currentThread().join()
    }

    /** The `data/` folder of the given work directory (`--workdir=…` or `STORE_WORKDIR`). */
    private fun resolveDataDir(args: Array<String>): Path = WorkDir.at(StoreConfig.resolveWorkDir(args, System.getenv())).dataDir
}
