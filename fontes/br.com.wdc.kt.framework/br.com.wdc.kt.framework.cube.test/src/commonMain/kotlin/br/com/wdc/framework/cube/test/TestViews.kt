package br.com.wdc.framework.cube.test

import br.com.wdc.framework.commons.concurrent.concurrentMutableMapOf
import br.com.wdc.framework.cube.Scope
import kotlin.reflect.KClass

/**
 * What draws each scope in a test: a factory per scope class, and the view made for each scope the first time a test
 * asks for it ([viewOf]). The views live as long as this registry, a field of the test's application: common code
 * has no weak map, so they go with the application rather than with each scope.
 *
 * ```kotlin
 * val views = TestViews<PetShopViewMock>()
 *     .register(LoginScope::class) { LoginViewMock(it) }
 *     .register(ShellScope::class) { ShellViewMock(it) }
 * val login = views.viewOf(rootScope.content, LoginViewMock::class)
 * ```
 *
 * @param V what the test's views have in common
 */
class TestViews<V : Any> {

    private val factories = concurrentMutableMapOf<KClass<*>, (Scope) -> V>()

    private val views = concurrentMutableMapOf<Scope, V>()

    /** The views of the scopes of [type] are made by [factory]. */
    @Suppress("UNCHECKED_CAST")
    fun <S : Scope> register(type: KClass<S>, factory: (S) -> V): TestViews<V> {
        factories[type] = { scope -> factory(scope as S) }
        return this
    }

    /**
     * The view of [scope], made the first time; `null` for no scope. For the test's own thread: two threads asking
     * at once for a new scope's view may each make one.
     *
     * @throws IllegalStateException when no factory is registered for its class
     */
    fun viewOf(scope: Scope?): V? {
        if (scope == null) return null
        views[scope]?.let { return it }
        val factory = factories[scope::class]
            ?: throw IllegalStateException("No view registered for scope ${scope::class.simpleName}")
        val made = factory(scope)
        return views.getOrPut(scope) { made }
    }

    /**
     * The view of [scope], as [type].
     *
     * @throws AssertionError when it is no [type]
     */
    @Suppress("UNCHECKED_CAST")
    fun <T : V> viewOf(scope: Scope?, type: KClass<T>): T {
        val view = viewOf(scope)
        if (!type.isInstance(view)) throw AssertionError("Expected a ${type.simpleName} for $scope, but $view")
        return view as T
    }
}
