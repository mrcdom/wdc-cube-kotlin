package br.com.wdc.store.presentation.presenter

import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeKeys
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.store.presentation.StoreApplication

/**
 * The names a place reads from and writes to the [CubeIntent], typed, on the framework's [CubeKeys]. **Each place has
 * one keys class, which declares the place and is the only one that knows its names** — even a place with no names
 * of its own yet; presenters never read or write the intent with a literal name, and navigate through the keys of
 * the destination (`CartKeys(app).flip()`).
 *
 * - **A two-letter prefix per class, unique in the application** ([PREFIX]); every name it declares starts with it
 *   (`pr-id`). Names live in a private table: `P` for parameters (they go in the address), `A` for attributes (they
 *   don't). To create a name, look only at your own file. `PlaceKeysTest` checks the prefixes are unique, that no name
 *   repeats within `P` or within `A` (one in each may match: the intent keeps them apart), and that the intent is
 *   read and written by name only here, by a name of `P` or `A`.
 * - **The keys declare the place**, in the companion, from the place of the keys they extend
 *   (`val PLACE = HomeKeys.PLACE.child("product", ::ProductPresenter)`), so the class tree is the place tree:
 *   `RootKeys` → `OpenKeys` → `LoginKeys`, and `RootKeys` → `RestrictedKeys` → `HomeKeys` → `ProductKeys`. The open
 *   and restricted places are guards: no scope, no view, only the rule of their area (a user, or none). A name is declared once, in the keys of whoever publishes it; the places
 *   below inherit it to read. [StoreApplication.PLACES] lists them all; `PlaceKeysTest` checks the tree.
 * - **The one name reused on purpose is the composition slot** ([showInParent] reads it, [withParentSlot] offers it): each
 *   level shows its scope in the slot it got and offers, under the same name, the slot of its content to the level below.
 * - **Validation is in the getter, which never throws**: the address is input from outside. A getter returns a usable
 *   value or `null`. A setter given the default (or `null`) removes the name from the address. The slot is the one
 *   exception: it never comes from the address, so reading a missing one fails.
 * - **Navigating starts from the state:** without an intent, the keys start from [StoreApplication.newIntent],
 *   which asks every live presenter what it shows — `ProductKeys(app).apply { productId = id }.flip()`.
 * - **Redirecting from inside `applyParameters` uses the intent in transit** (`HomeKeys(app, intent).flip()`), not a new
 *   one: that presenter is not accepted yet, and a new intent would lose what the address just brought.
 */
open class RootKeys protected constructor(app: StoreApplication, intent: CubeIntent?, place: CubeTreePlace) :
    CubeKeys<StoreApplication>(app, intent, place) {

    constructor(app: StoreApplication, intent: CubeIntent? = null) : this(app, intent, PLACE)

    companion object {
        const val PREFIX = "rt"

        /** The root: the page frame ([RootPresenter]); alone, it goes on to the restricted area. */
        val PLACE: CubeTreePlace = CubeTreePlace.root("public") { app: StoreApplication -> RootPresenter(app) }
    }

    private object A {
        /** Where the level below shows its view; each level republishes it for the next. */
        const val PARENT_SLOT = "$PREFIX-parent-slot"
    }

    /**
     * Shows [scope] in the slot the parent offered; a level with content offers a slot of its own for the level below
     * ([withParentSlot]). The slot never comes from the address: the parent puts it in the same navigation, so a
     * missing one is a mistake in the parent, and this fails, naming the place.
     */
    fun showInParent(scope: Scope) = intent.showScope(A.PARENT_SLOT, scope, place)

    /** Offers [slot] to the level below, where it shows its scope. */
    fun withParentSlot(slot: ScopeSlot) = apply { intent.setScopeSlot(A.PARENT_SLOT, slot) }
}
