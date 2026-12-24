package br.com.wdc.framework.cube

/**
 * [first] with [next] kept in it as suppressed, or [next] when there is no first. A failure is never kept in itself:
 * a step that throws again the failure already held leaves it as it is (on the JVM, `addSuppressed` would refuse it,
 * and the steps after would not run).
 */
internal fun joined(first: Throwable?, next: Throwable): Throwable {
    if (first == null) return next
    if (first !== next) first.addSuppressed(next)
    return first
}
