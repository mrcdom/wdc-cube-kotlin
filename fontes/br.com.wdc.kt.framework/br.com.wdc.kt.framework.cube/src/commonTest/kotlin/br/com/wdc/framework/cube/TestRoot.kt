package br.com.wdc.framework.cube

/**
 * The root of a test's place tree: the first step of every navigation, showing the [scope] it is given (the page
 * frame, if the test has one). [onApply] is its `applyParameters`; by default it hands the navigation on.
 */
internal class TestRoot(
    app: CubeApplication,
    scope: Scope = EmptyScope(),
    private val onApply: suspend (intent: CubeIntent, initialization: Boolean, deepest: Boolean) -> Boolean = { _, _, _ -> true },
) : AbstractCubePresenter<CubeApplication, Scope>(app, scope) {

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean =
        onApply(intent, initialization, deepest)
}
