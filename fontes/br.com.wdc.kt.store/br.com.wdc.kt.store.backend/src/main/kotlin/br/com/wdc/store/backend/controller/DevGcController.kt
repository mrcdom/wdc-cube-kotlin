package br.com.wdc.store.backend.controller

import io.javalin.config.JavalinConfig
import java.lang.management.ManagementFactory

/**
 * Dev-only endpoint that requests a JVM garbage collection cycle and waits for it to reduce the heap before returning
 * the updated heap snapshot.
 *
 * Used by load tests to establish a stable, post-GC baseline before each measurement round, preventing cross-round
 * heap drift from skewing the per-session delta.
 *
 * ```
 *   POST /__dev/gc
 *   → 200 {"usedBytes": 134217728, "maxBytes": 10737418240, "gcRequested": true}
 * ```
 *
 * The endpoint calls `System.gc()` (a suggestion — the JVM may ignore it or defer it) and then sleeps to give ZGC / G1
 * time to complete at least one concurrent cycle before measuring and returning. It is intentionally simple: this is a
 * load-test utility, not production code.
 */
object DevGcController {

    /**
     * Milliseconds to wait after requesting GC before reading the heap.
     *
     * ZGC runs concurrently: a full cycle on a 10 GB heap can take 3–5 s. Sleeping 4 s after `System.gc()` gives ZGC
     * time to complete at least one full concurrent cycle so the snapshot reflects a post-GC state. G1GC/Shenandoah
     * complete faster (~1 s), so 4 s is safe for all collectors.
     */
    private const val GC_SETTLE_MS = 4_000

    fun configure(config: JavalinConfig) {
        config.routes.post("/__dev/gc") { ctx ->
            // Two hints improve coverage: the first triggers the cycle, the second collects objects finalized during
            // the first cycle.
            System.gc()
            Thread.sleep(GC_SETTLE_MS.toLong())
            System.gc() // second pass for objects finalized in first cycle
            Thread.sleep(GC_SETTLE_MS / 4L) // short settle for the second pass
            val heap = ManagementFactory.getMemoryMXBean().heapMemoryUsage
            ctx.status(200).json(
                mapOf(
                    "gcRequested" to true,
                    "usedBytes" to heap.used,
                    "maxBytes" to heap.max,
                ),
            )
        }
    }
}
