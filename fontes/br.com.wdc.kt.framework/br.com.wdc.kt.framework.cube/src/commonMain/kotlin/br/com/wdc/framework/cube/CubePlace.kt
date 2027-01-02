package br.com.wdc.framework.cube

import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * A place in an application's place tree: it knows its parent, so the [path] from the root to it is the navigation
 * that reaches it — [CubeApplication.flip] steps through it.
 *
 * The tree hangs from a root ([root]), a place like the others: it has a presenter, the first step of every path. It
 * owns the page frame (the slot of the first level, the dialogs) and goes on to a place below when the navigation
 * stops at it, since it has no screen of its own.
 *
 * Applications declare each place in the keys class of that place ([CubeKeys]), built from the place of the keys it
 * extends, so the tree of keys classes is the tree of places:
 *
 * ```kotlin
 * companion object {
 *     val PLACE = CubePlace.root("public") { app: MyApplication -> RootPresenter(app) }  // in RootKeys
 *     val PLACE = HomeKeys.PLACE.child("product") { app: MyApplication -> ProductPresenter(app) }  // in ProductKeys
 * }
 * ```
 *
 * **Ids grow in creation order**, and a place is created after its parent, so a child always has a larger id than
 * its ancestors: the navigation releases presenters in descending id order, leaves first. A place is an immutable
 * definition shared by every application in the process.
 *
 * [name] is what the address carries, given as is (it need not repeat the parent's name). An address the application
 * reads ([CubeIntent.parse]) names a place it has not resolved yet: a place outside any tree, known only by its name
 * ([isUnresolved]), with no presenter.
 */
@OptIn(ExperimentalAtomicApi::class)
class CubePlace private constructor(
    /** What the address carries. */
    val name: String,
    /** The place this one is nested in; `null` for a root, and for an unresolved place. */
    val parent: CubePlace?,
    /** What builds the presenter; `null` for an unresolved place, which has none. */
    private val factory: ((CubeApplication) -> CubePresenter)?,
) {

    /** Unique, growing from the root to the leaves; `-1` for an unresolved place. */
    val id: Int

    /**
     * The places from the root down to this one, both included: the steps of the navigation that reaches it. Empty
     * for an unresolved place.
     */
    val path: List<CubePlace>

    init {
        if (factory == null) {
            id = -1
            path = emptyList()
        } else {
            require(name.isNotEmpty() && name.none { it.isWhitespace() || it in "?&#=" }) {
                "A place name cannot be empty or contain white space, '?', '&', '#' or '=': '$name'"
            }
            id = lastId.incrementAndFetch()
            path = if (parent == null) listOf(this) else parent.path + this
        }
    }

    /** The root of this place's tree; `null` for an unresolved place, which belongs to none. */
    val root: CubePlace? get() = path.firstOrNull()

    /** Whether this is a root ([root]). */
    val isRoot: Boolean get() = parent == null && !isUnresolved

    /** Whether this is a place known only by name, outside any tree: what [CubeIntent.parse] gives. */
    val isUnresolved: Boolean get() = id == -1

    /**
     * A place nested in this one, whose presenter [factory] builds for an application of type [A].
     *
     * @throws IllegalStateException if this place is unresolved
     */
    fun <A : CubeApplication> child(name: String, factory: (A) -> CubePresenter): CubePlace {
        check(!isUnresolved) { "The unresolved place ${this.name} cannot have children" }
        return CubePlace(name, this, typed(factory))
    }

    /** Whether [other] is this place or nested somewhere below it. */
    operator fun contains(other: CubePlace): Boolean = other.path.getOrNull(path.size - 1) === this

    /**
     * This place's presenter, for [app].
     *
     * @throws IllegalStateException if this place is unresolved
     */
    internal fun createPresenter(app: CubeApplication): CubePresenter =
        (factory ?: throw IllegalStateException("The unresolved place $name has no presenter"))(app)

    override fun toString(): String = name

    companion object {
        private val lastId = AtomicInt(-1)

        /**
         * The root of a place tree, whose presenter [factory] builds for an application of type [A]: the first step
         * of every navigation. An application has one ([CubeApplication.rootPlace]).
         */
        fun <A : CubeApplication> root(name: String, factory: (A) -> CubePresenter): CubePlace =
            CubePlace(name, null, typed(factory))

        /** A place outside any tree, known only by [name]: what [CubeIntent.parse] gives before it is resolved. */
        internal fun unresolved(name: String): CubePlace = CubePlace(name, null, null)

        @Suppress("UNCHECKED_CAST")
        private fun <A : CubeApplication> typed(factory: (A) -> CubePresenter): (CubeApplication) -> CubePresenter =
            { app -> factory(app as A) }
    }
}
