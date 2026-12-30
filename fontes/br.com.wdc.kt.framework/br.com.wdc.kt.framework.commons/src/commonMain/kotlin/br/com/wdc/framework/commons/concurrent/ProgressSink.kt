package br.com.wdc.framework.commons.concurrent

/**
 * Where a long piece of work reports how far it got, and asks whether its result is still wanted. Safe to use from any
 * thread; what gets the reports decides what becomes of them (a presenter's delivery applies the newest in a turn of
 * its own).
 *
 * @param P what the work reports
 */
fun interface ProgressSink<in P> {

    /** Reports [value]. */
    fun report(value: P)

    /**
     * Whether the result is still wanted: `false` once whoever waits for it no longer does. Long work checks it and
     * may stop early.
     */
    val wanted: Boolean get() = true

    /**
     * Whether anything takes the reports: `false` for [none], and for a sink made [from] it. A runner asks for no
     * task, and no reports, for a sink that does not listen.
     */
    val listens: Boolean get() = true

    /**
     * A sink that takes values of another kind and reports them here, each turned by [map]; it is wanted while this
     * one is.
     */
    fun <Q> from(map: (Q) -> P): ProgressSink<Q> {
        val target = this
        return object : ProgressSink<Q> {
            override fun report(value: Q) = target.report(map(value))

            override val wanted: Boolean get() = target.wanted

            override val listens: Boolean get() = target.listens
        }
    }

    companion object {
        /** A sink nobody listens to: it drops every report, and the result is always wanted. */
        fun <P> none(): ProgressSink<P> = Nobody
    }

    /** What [none] gives: one sink for every kind of report. */
    private object Nobody : ProgressSink<Any?> {
        override fun report(value: Any?) {
            // nobody listens
        }

        override val listens: Boolean get() = false
    }
}
