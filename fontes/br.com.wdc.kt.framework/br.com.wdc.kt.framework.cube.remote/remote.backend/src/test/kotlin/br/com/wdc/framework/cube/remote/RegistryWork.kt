package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.concurrent.ThreadScheduledExecutor
import br.com.wdc.framework.commons.util.Defer

/** A registry's background work ([RemoteApplicationRegistry.init]), started and stopped by a test. */
internal class RegistryWork(private val registry: RemoteApplicationRegistry) {

    private val cleanUp = Defer()

    fun start() {
        stop()
        registry.init(SCHEDULER, cleanUp)
    }

    fun stop() {
        cleanUp.run()
    }

    companion object {
        /** Shared by the tests, and never closed: its threads are virtual. */
        val SCHEDULER = ThreadScheduledExecutor.ofVirtualThreads("test-registry")
    }
}
