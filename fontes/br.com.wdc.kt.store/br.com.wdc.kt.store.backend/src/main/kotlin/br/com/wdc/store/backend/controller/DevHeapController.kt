package br.com.wdc.store.backend.controller

import io.javalin.config.JavalinConfig
import java.lang.management.ManagementFactory

/**
 * Dev-only endpoint that reports the server's current JVM heap usage.
 *
 * Used by load tests to measure server-side memory consumption per session without requiring a JMX connection.
 *
 * ```
 *   GET /__dev/heap
 *   → 200 {"usedBytes": 134217728, "maxBytes": 10737418240, "committedBytes": 268435456}
 * ```
 */
object DevHeapController {

    fun configure(config: JavalinConfig) {
        config.routes.get("/__dev/heap") { ctx ->
            val heap = ManagementFactory.getMemoryMXBean().heapMemoryUsage
            ctx.status(200).json(
                mapOf(
                    "usedBytes" to heap.used,
                    "maxBytes" to heap.max,
                    "committedBytes" to heap.committed,
                ),
            )
        }
    }
}
