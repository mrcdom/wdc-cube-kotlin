package br.com.wdc.framework.cube

/**
 * An entry point of a presenter: the view calls it, inside its own launch (`safeCall { scope.onBuy() }`); a test calls
 * it directly and sees the result on the next line. Mostly an [Event] a scope declares (`val onBuy = event(1)`) and
 * its presenter binds (`scope.onBuy.bind { onBuy() }`); also a codeless action the presenter makes with `action { … }`
 * for what no client fires ([AbstractPresenter]). Both are guarded.
 */
fun interface Action {
    suspend operator fun invoke()

    companion object {
        /** Does nothing: an action field before something is assigned to it. */
        val NOOP: Action = Action {}
    }
}

/** An [Action] that takes a value from the view. */
fun interface ActionOf<T> {
    suspend operator fun invoke(value: T)

    companion object {
        fun <T> noop(): ActionOf<T> = ActionOf {}
    }
}

/** An [Action] that takes two values from the view. */
fun interface ActionOf2<T, U> {
    suspend operator fun invoke(first: T, second: U)

    companion object {
        fun <T, U> noop(): ActionOf2<T, U> = ActionOf2 { _, _ -> }
    }
}

/** An action with three values, as [ActionOf2]. */
fun interface ActionOf3<T, U, V> {
    suspend operator fun invoke(first: T, second: U, third: V)

    companion object {
        fun <T, U, V> noop(): ActionOf3<T, U, V> = ActionOf3 { _, _, _ -> }
    }
}
