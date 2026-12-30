package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.concurrent.ThreadScheduledExecutor

/** A registry's background work ([RemoteApplicationRegistry.start]), started and stopped by a test. */
internal class RegistryWork(private val registry: RemoteApplicationRegistry) {

    private var running: AutoCloseable? = null

    fun start() {
        stop()
        running = registry.start(SCHEDULER)
    }

    fun stop() {
        running?.close()
        running = null
    }

    companion object {
        /** Shared by the tests, and never closed: its threads are virtual. */
        val SCHEDULER = ThreadScheduledExecutor.ofVirtualThreads("test-registry")
    }
}
