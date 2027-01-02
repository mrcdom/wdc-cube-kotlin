# Cube Architecture — Navigation Mechanism

## Table of Contents

- [Overview](#overview)
- [Core Components](#core-components)
  - [CubePlace](#cubeplace)
  - [CubePresenter](#cubepresenter)
  - [CubeIntent](#cubeintent)
  - [ScopeSlot](#scopeslot)
  - [Scope](#scope)
  - [Actions](#actions)
  - [Dialogs](#dialogs)
  - [Segments](#segments)
  - [Child presenters](#child-presenters)
  - [Keys classes](#keys-classes)
  - [The views and their lifecycle](#the-views-and-their-lifecycle)
  - [CubeApplication](#cubeapplication)
  - [CubeNavigation](#cubenavigation)
- [Internal Data Model](#internal-data-model)
- [Navigation Cycle — Step by Step](#navigation-cycle--step-by-step)
  - [1. Building the Route](#1-building-the-route)
  - [2. Executing the Steps](#2-executing-the-steps)
  - [3. Commit — Successful Navigation](#3-commit--successful-navigation)
  - [4. Rollback — Navigation Failure](#4-rollback--navigation-failure)
- [Interruption and Redirect](#interruption-and-redirect)
  - [The Problem](#the-problem)
  - [The Solution — Presenter Migration](#the-solution--presenter-migration)
  - [Request from outside during a navigation](#request-from-outside-during-a-navigation)
  - [`false` in applyParameters](#false-in-applyparameters)
  - [Detailed Flow of an Interruption](#detailed-flow-of-an-interruption)
  - [Chained Interruptions](#chained-interruptions)
- [Mechanism Guarantees](#mechanism-guarantees)
- [Release Order — Leaf-First](#release-order--leaf-first)
- [Protection Against Infinite Recursion](#protection-against-infinite-recursion)
- [Complete Scenarios](#complete-scenarios)
  - [Normal Navigation with Reuse](#normal-navigation-with-reuse)
  - [Redirect during Navigation](#redirect-during-navigation)
  - [Rollback after an Exception](#rollback-after-an-exception)
- [Suspend and Coroutines in Cube MVP](#suspend-and-coroutines-in-cube-mvp)
  - [The Execution Model](#the-execution-model)
  - [The presenterScope — Serializing Actions](#the-presenterscope--serializing-actions)
  - [The Suspend / Synchronous Boundary](#the-suspend--synchronous-boundary)
  - [The safeCall Pattern — Bridge between View and Presenter](#the-safecall-pattern--bridge-between-view-and-presenter)
  - [Presenter Lifecycle and Suspend](#presenter-lifecycle-and-suspend)
  - [Segments — Panels without a Presenter](#segments--panels-without-a-presenter)
  - [When to Use and When NOT to Use Suspend](#when-to-use-and-when-not-to-use-suspend)
  - [Practical Rules for the Developer](#practical-rules-for-the-developer)
  - [Parallel Asynchronous Dispatch — Fire-and-Forget with a Result](#parallel-asynchronous-dispatch--fire-and-forget-with-a-result)

---

## Overview

Cube is an **application state management** solution based on the MVP (Model-View-Presenter) pattern. Unlike approaches that require immutable, unidirectional state, Cube uses **mutable scopes**: presenters manipulate the values their views show (a `Scope`) directly, and the view re-renders when they change. This decision simplifies presentation code by eliminating the ceremony of immutable copies and reducers.

A central principle of the architecture is the **complete decoupling of presentation logic from the view technology**. Presenters are plain Kotlin classes with no dependency on any UI framework. The rendering technology (Compose Multiplatform, React, SwiftUI or anything else) is a **project choice**, not something the framework imposes. This lets the same presentation code be shared across different platforms, each implementing only the view layer.

`CubeNavigation` is the framework's navigation engine. It orchestrates the **presenter lifecycle** during screen transitions, treating navigation as an **atomic transaction**: either all steps are applied successfully (commit), or the previous state is restored (rollback).

The mechanism was designed to handle a critical scenario: **redirects during navigation**. A presenter may, inside `applyParameters()`, start a new navigation (for example, redirecting an unauthenticated user to the login screen). This **interrupts** the current navigation and starts another, and the framework guarantees that no created presenter is lost without having `release()` called.

---

## Core Components

### CubePlace

Represents a **navigation destination**: one class, a node of the application's place tree. Each place has:

- **`id: Int`**: unique numeric identifier, used as the key in the presenter map
- **`name: String`**: symbolic name for deep-linking (e.g. `"home"`, `"product"`), what the address carries, given as is
- **`parent`** and **`path`**: the place it is nested in, and the places from the root down to it, the navigation that reaches it
- the factory of its presenter, given when it is made

```kotlin
class CubePlace private constructor(…) {
    val id: Int
    val name: String
    val parent: CubePlace?
    val path: List<CubePlace>
    val root: CubePlace?
    val isRoot: Boolean
    val isUnresolved: Boolean
    fun <A : CubeApplication> child(name: String, factory: (A) -> CubePresenter): CubePlace
    operator fun contains(other: CubePlace): Boolean

    companion object {
        fun <A : CubeApplication> root(name: String, factory: (A) -> CubePresenter): CubePlace
    }
}
```

The tree hangs from a root, a place like the others with a presenter of its own — `CubePlace.root(name, factory)` — and the first step of every path (`path` starts with it; `place.root` is it). `root.child(name, factory)` makes a top-level place, and `place.child(name, factory)` nests a place in another. IDs follow a **hierarchical convention**: they grow in creation order and a child is always created after its parent, so lower IDs are closer to the root and higher IDs are leaves. The release order relies on this (leaf-first, i.e. higher IDs first). `app.flip(place, intent)` steps through the path: it is what the keys classes call (next section).

An address the application reads (`CubeIntent.parse`) names a place it has not resolved yet: an *unresolved* place, known only by its name, outside any tree (`isUnresolved`, id `-1`, an empty `path`, no root and no presenter). `app.flip(address)` resolves the name among the application's places (`placeOf`).

### CubePresenter

Interface every presenter must implement. It defines the lifecycle contract:

```kotlin
interface PresenterBase {
    val app: CubeApplication
    fun commitComputedState() {}
    fun release()
}

interface CubePresenter : PresenterBase {
    suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean
    fun publishParameters(intent: CubeIntent) {}
    override fun release()
}
```

| Method | When it is called | Responsibility |
|--------|-----------------|------------------|
| `applyParameters` | During `execute()` | Receive parameters, load what to show, hand the scope to the parent's slot (`keys.showInParent(scope)`). Returns `true` to continue, `false` to stop. |
| `publishParameters` | During `newIntent()` | Export the presenter's current state to the intent (for deep-linking and history). |
| `commitComputedState` | Once per paint cycle, right before the scopes are read for painting | Compute the derived fields the view reads. The rendering technology's scheduler calls `CubeApplication.commitComputedState()`, which runs every live presenter's. The remote host calls it in a turn of the actions only: a write made while an action holds the turn goes without it, and a later write computes it ([ADR 0092](adr/0092-only-the-presenters-code-waits-for-the-turn-when-the-host-writes.md)). |
| `release` | When the presenter is discarded | Free resources (listeners, connections); empty by default. It releases no view: the scopes it showed leave the screen when they leave their parent's field, and the rendering technology lets go of their views. **Called exactly once.** |

Presenters with a screen extend **`AbstractCubePresenter`**, which extends **`AbstractPresenter`**: the application, its scope — given in the constructor (`AbstractCubePresenter<App, CartScope>(app, CartScope())`), typed, and bound to the application there — and the guarded binding of its scope's events (`bind`) and of codeless actions (`action`, `actionOf`, `actionOf2`). A presenter never creates a view. A presenter with nothing to show (the WDC Store's guard places, below) can implement `CubePresenter` directly.

### CubeIntent

Data container that travels through the navigation hierarchy. It carries two kinds of data:

- **Parameters** (`MutableMap<String, Any?>`): serializable route data, used for deep-linking and browser history (e.g. `pr-id=42`)
- **Attributes** (`MutableMap<String, Any?>`): ephemeral transaction data, such as the `ScopeSlot`s for parent-child wiring

```kotlin
class CubeIntent {
    var place: CubePlace?
    // Parameters: getParameterAsString(), setParameter(), etc.
    // Attributes: setAttribute(), getAttribute(), setScopeSlot(), getScopeSlot()
}
```

### ScopeSlot

Composition mechanism. A presenter shows its **scope**, not a view: the parent creates a slot, offers it in the intent (the keys' `withParentSlot`), and keeps what it receives in a field of its own scope. The parent's view draws that scope in a slot of its own. `null` empties the slot. There is no direct coupling between parent and child, and neither knows a view.

```kotlin
fun interface ScopeSlot {
    fun setScope(scope: Scope?)
}

// parent (HomePresenter)
private val contentSlot = ScopeSlot { setContent(it) }   // scope.content = it
HomeKeys(app, intent).withParentSlot(contentSlot)        // offered to the level below

// child (CartPresenter.applyParameters)
CartKeys(app, intent).showInParent(scope)                // read on every call
```

The slot never comes from the address: the parent puts it in the intent in the same navigation, before the child's `applyParameters` runs. So showing a scope where no parent offered a slot (`showInParent`, over `CubeIntent.showScope`) fails with an error that names the place (`cart: no slot was offered by its parent`): a missing slot is a mistake in the parent, and the navigation fails and is undone instead of being refused without a word (ADR 0108).

### Scope

A scope is what a presenter shows: the values its view paints, as plain mutable fields, and the events the view fires. Extend `Scope` and declare each field with `prop(...)`: assigning a value different from the current one (`!=`, so lists compare by content) is a change, and the scope tells its **updater** — whatever draws it — so its view repaints. The presenter binds it once, with `bind(...)`, and asks for no repaint by hand:

```kotlin
class CartScope : Scope() {
    /** One row per product in the cart, each a view of its own. */
    var rows: List<CartItemScope> by scopes()

    var total: Double by prop(0.0)
    var error: ScopeError<Message>? by prop(null) // the code and a key with its arguments; the view translates it

    val onBuy = event(1)
    val onOpenProducts = event(3)
}

// the scope is given when the presenter is made: `scope` is a CartScope from the first line of the constructor
class CartPresenter(app: StoreApplication) : AbstractCubePresenter<StoreApplication, CartScope>(app, CartScope()) {

    private fun alertPurchaseOfEmptyCart() {
        scope.error = ScopeError(3, Message.errorCartEmptyPurchase()) // the view repaints; several changes in a row still cost one paint
    }
}
```

**A scope writes itself as JSON** (`write(instanceId, json, viewIdOf)`, `toJson(instanceId, viewIdOf)`, and `write(instanceId, json, since, viewIdOf)` for a patch), for views that receive it serialized (the remote React view), with no code per scope. `prop(...)` registers each field as it is declared, under its property's name, which the delegate is given (no name is written twice, and no class is read); a name declared twice in one scope, as an override of a declared property does, is refused when the scope is made, and a message about a field names it (`CartScope.rows`) ([ADR 0181](adr/0181-a-prop-is-named-by-its-property-once.md)). `write` follows these rules:

- the fields go out in declaration order, after `"#"` (the view instance);
- `null` and blank strings are left out; numbers and booleans always go;
- a field holding a `Scope` (the scope of the level below, a segment) goes as `"<name>ViewId"`, with the instance id of the view that draws it (given by the `viewIdOf` function the caller passes — the remote React host, which makes the view there); a list declared with `scopes()` goes as `"<name>ViewIds"`, empty included; without `viewIdOf`, both are left out. A list of scopes goes only in a field declared with `scopes()`: a plain field (`prop`, `keptProp`) refuses one as it goes in, naming the field ([ADR 0096](adr/0096-the-core-and-the-remote-view-take-the-better-form.md));
- lists, maps, enums, `ScopeValue` and `Externalizable` values are written as themselves; any other type fails, naming the field, and so does a presenter, the application or a scope inside a value (`CustomerScope.tabs cannot be written: it holds a DataTab, which is no data`);
- every field goes, and the scope's events and any plain `var` never do (the password reaches the presenter only as the argument of the login's event). What only the presenter reads is the presenter's own state ([below](#a-plain-field-or-state)).

**After its first write, a scope goes as a patch** ([ADR 0061](adr/0061-a-scope-goes-as-a-patch-of-what-changed.md)). Each change of a field takes a tick of a clock shared by every scope (`Scope.stamp()`); `write(instanceId, json, since, viewIdOf)` writes, for a view whose client has the scope as it was at `since`, only the fields changed after it, marked `"~": true` — or nothing, when none did. A field the whole scope would leave out goes as `null` there, under the name it would use. A change no field sees (`changed()`) makes the next write whole; a value the view wrote back with `setSilently` (what the user typed) is not patched, since the client has it. `since = null` writes the whole scope. The remote view keeps the tick ([RemoteViewImpl](../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/remote.backend/src/main/kotlin/br/com/wdc/framework/cube/remote/RemoteViewImpl.kt)) and the views each field refers to, so that a patch releases only what the fields it rewrote let go of.

A struct of the presentation that a field holds implements **`ScopeValue`** (`fun writeJson(json: ExtensibleObjectOutput)`) and writes itself as one JSON value. Marked `@ScopeStruct`, that JSON is generated from its constructor at compile time, by `framework-api-processor` ([ADR 0209](adr/0209-the-json-of-a-scopes-structure-is-generated-from-its-constructor.md)): `override fun writeJson(json: ExtensibleObjectOutput) = ProductInfoJson.write(json, this)`. It is **equal by value** (the Store's are `data class`es, `ScopeStructEqualityTest`): a field ignores a value `==` to the one it holds, so a list loaded again with the same data is no change and does not go again ([ADR 0062](adr/0062-a-value-set-again-equal-is-no-change-and-a-field-is-drawn-again-alone.md)). Override `write` only for a shape these rules can't give.

**What the fields cannot see:** a change *inside* an object already assigned — a field of a nested object, or an object shared with someone who mutates it. Assign a new value (a copy); or call `scope.touch(scope::field)`, which draws that field again with the value it holds (a remote client gets it alone); or, for what no field holds, `scope.changed()`, which sends the whole scope. A list, a set or a map is copied when it is assigned, into a read-only copy of the framework's own: the collection it came from can change without reaching the field, and changing the copy fails (on the JVM, the cast to a mutable type and a change through the Java interface) ([ADR 0042](adr/0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md)).

**Two other kinds of write.** A field declared `by keptProp(initial)` is left as it was set by a navigation that fails: it holds what is said to the user (the Store's toast, `RootScope.errorMessage` and `errorSeq`). `scope.setSilently(scope::field, value)` writes with no repaint and outside the journal: it is how a view writes back what the user types (the Compose login, for the user name), and what it writes stays when a navigation that runs meanwhile fails. It is refused on a field that holds scopes. Declare collection fields as `List`, `Set` or `Map`: a field typed `MutableList` or `ArrayList` would hold the read-only copy and fail at run time.

A new view needs no repaint request either: every rendering technology paints the current scope when the view is created. Keep in the scope what the view shows — the WDC Store home keeps the cart count as a field, set by the cart's change listener. For state the view reads from somewhere else, `scope.changed()` tells the updater.

**The updater.** The framework knows nothing of views: a scope has one updater, a function the rendering technology installs when it starts drawing the scope (`setUpdater(updater)`), and a change calls it, on the thread that made it. `clearUpdater(updater)` takes it back only if it is still the same instance, so a view that stopped drawing the scope does not take the updater of one that started. A scope with no updater just keeps its values. One updater per scope means one view draws a scope at a time. See [The views and their lifecycle](#the-views-and-their-lifecycle).

### Actions

An action is an entry point of a presenter, declared by its scope as an **event**: `event(code)` (no value), `eventOf(code, param)` (one value) and `eventOf2(code, first, second)` (two values) and `eventOf3(code, first, second, third)` (three), which make an `Event`, an `EventOf<T>` or an `EventOf2<T, U>` (`ScopeEvent`). The scope says what each event carries, and how a remote client sends it: its code, and how to read each value from the form data (`FormParam.asLong/asInt/asString(name)`, `FormParam.asEnum<E>(name)` for a constant by its name, none for an absent or empty value, `FormParam.asSort<Fields>(name)` for a list's order, its terms by name, comma-separated (`UNIT_PRICE:desc,NAME`, [ADR 0151](adr/0151-a-lists-order-is-typed-terms-from-the-address-to-the-criteria.md)), or `FormParam.ciphered(name)` for a password). The presenter binds a body to each event of its scope, once, in its constructor, with `bind` (`AbstractPresenter`) ([ADR 0073](adr/0073-events-are-declared-by-the-scope.md)):

```kotlin
// CartScope
val onBuy = event(1)
val onOpenProducts = event(3)

// CartPresenter
init {
    scope.onBuy.bind { onBuy() }
    scope.onOpenProducts.bind { onOpenProducts() }
}
```

An event is an `Action`, `ActionOf<T>`, `ActionOf2<T, U>` or `ActionOf3<T, U, V>` (a `suspend operator fun invoke`). The view calls it, inside its own launch: `safeCall { scope.onBuy() }` (Compose, native web), `safeAction("buy") { scope.onBuy() }` (native Android and iOS). A test calls it directly and sees the result on the next line. The body is a private method of the presenter, named after the action it backs (`onBuy` for `scope.onBuy`; [ADR 0015](adr/0015-action-handlers-carry-the-action-name.md)); presenters have no public action methods.

**The guard.** Every bound action catches what its body did not handle and hands it to `onActionFailure`, which by default calls `CubeApplication.alertUnexpectedError` (in the WDC Store the user sees, in their language, the text of its code for an action's failure ([ADR 0053](adr/0053-an-actions-failure-is-shown-by-the-text-of-its-code.md)); for any other, the catalog message `error.unexpectedWithCause` — or `error.unexpected` —; and the log gets the stack trace). At the end, failing or not, it calls `app.updateHistory()`, since the action may have changed what the presenters publish; an action a presenter runs inside `applyParameters`, before the composition is accepted, does not, and the navigation publishes once, when it ends, accepted or undone ([ADR 0202](adr/0202-an-action-inside-a-navigation-publishes-no-address.md)). Expected failures (an invalid item, an offline database) stay in the body, which turns them into messages of its own. `CancellationException` passes through.

**One action at a time.** The guarded actions of an application run through `CubeApplication.runAction`: an action that starts while another waits on I/O waits for it to finish (a `Mutex` per application; no thread is blocked). The ones that wait run in the order they arrived (the `Mutex` is fair). Two clicks on "Buy" make one purchase after the other, never interleaved, and no action sees another one's state halfway. An action that runs another one (directly, or in a coroutine it starts) runs it at once: the lock goes along with the coroutine context. Navigation keeps its own rule (below).

**Waiting inside an action.** A question the user may never answer ("Are you sure?") is a dialog of the framework, which does not wait (see [Dialogs](#dialogs), [ADR 0052](adr/0052-a-presenter-asks-and-tells-through-the-applications-dialogs.md)). A wait that is part of one action's work uses `app.await(answer)` (a `Deferred`): the action gives up the turn while it waits, so the click that answers, Back or a push can run, and then waits for its turn again behind the ones that arrived meanwhile. When it resumes, what it read before may have changed (the page may be gone). Only the action's own coroutine may call it (not a coroutine it started, which takes turns like any other while the action waits), once at a time; `await` is refused outside an action of the application and inside a navigation ([ADR 0042](adr/0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md)).

**Remote views: event codes.** A remote view fires an event by its code, with the form data of its view; `Scope.dispatch(eventCode, formData)` reads the event's values with its `FormParam`s and runs it:

```kotlin
// ProductScope
val onAddToCart = eventOf(2, FormParam.asInt("p.quantity"))
```

A scope refuses a code declared twice, and an event refuses a second body. A code the scope does not declare, an event no presenter bound, and a form value that does not convert to what the event reads (`FormParam.read`), are the client's mistake: a `ClientInputException`, which the remote host discards with a line in its log and no alert ([ADR 0026](adr/0026-what-a-remote-client-gets-wrong-is-discarded.md)). The values are read before the guard runs, so such a mistake never reaches `onActionFailure`.

**The fields of a form are one declaration each** ([ADR 0152](adr/0152-a-form-field-is-one-declaration-of-the-scope.md)). What the user types into a form, that the presenter reads, is a field of the scope that holds the value and says when it reaches the host:

```kotlin
// a scope of an address form
var street: String? by field(FormParam.asString("street"), "")              // with the page's next event
var postalCode: String? by liveField(5, FormParam.asString("postalCode"), "")  // at once, as a silent event
```

It is read and set as any `prop`. Its form data name is the property's own name (the scope refuses another, and a ciphered one: a secret is an event's argument). A `field` goes with the page's next event, of any of its views: the remote host takes it before that message's events run (`Scope.sync(formData)`), so a value read only on a save costs no message of its own. A `liveField` goes at once, as a silent event with its code. The presenter binds a reaction only where it has one, once, in its constructor: `scope.onInput(scope::postalCode) { onPostalCode(it) }`; it runs guarded, as an event's body, and only when the value changed. What the user typed is held without a repaint (the view shows it) and outside any navigation's journal; what the presenter sets afterwards (a value normalized as it was typed) goes out as any change, and a value equal to what was typed does not. Every input, from either kind of view, runs as an action of the presenter that holds the scope (the one made with it, or, for a segment or a row, the one of the scope that first held it): a released presenter takes nothing, the address is published again after it, and a scope of no application refuses it. A local view writes with `scope.input(scope::street, text)` (a `suspend` call, in the turn of the actions); since it repaints nothing and runs in its turn, a local view keeps its own text for the field and draws from it, as with `setSilently`. A remote one writes through the writer its generated emitter has for the field (`send.street(text)`), which keeps the client's copy of the scope too, so a remote view binds the field directly (`value={scope.street}`, with no text of its own). A field holds a text, a number, a boolean, an enum, a day, a moment or a time (`LocalDate`, `LocalDateTime`, `LocalTime`, which go as ISO text: [ADR 0156](adr/0156-a-day-a-moment-and-a-time-travel-as-iso-text-typed-in-every-client.md)): the scope refuses a field of files or of a list's order. Form data whose names are neither the view's fields nor values of its events, or whose values do not convert, is the client's mistake: none of that view's form data is taken, and none of its events in that message runs. A silent event stays for what a view measures (the Home's capacity).

**A form's checks run together, each mark declared next to its field** ([ADR 0157](adr/0157-a-forms-checks-run-together-and-each-mark-is-declared-next-to-its-field.md)). A mark is declared beside its field, `var cardError: Message? by markOf(::card)` (`null` for nothing, its type the property's own), and the scope checks the link as it is made: named `<field>Error`, of a form field of the same scope declared before it, one per field. On the wire it is a plain prop under its own name, drawn by the view next to the field, and the generated contract documents it as the field's mark ("The mark of `card`"). The presenter declares the checks once, in order, over its scope; each names the field and its mark, which must be the one the scope declared:

```kotlin
private val form = formChecks()
    .onSubmit(scope::name, scope::nameError, ::required)  // marked once the form was submitted
    .atOnce(scope::card, scope::cardError, ::checkDigit)  // marked as soon as the value is wrong
    .tracks(scope::newsletter)                             // no checks, but an input makes the form changed
    .changedIn(scope::dirty)                               // the form's `changed`, for the view

private suspend fun onSave() {
    if (!form.submit()) return // every field marked
    …
}
```

Each input that changes the value of a checked or tracked field runs every check after the field's reaction, guarded, in the same turn; a field's mark is the first of its checks that finds something wrong. `valid()` answers without marking, `check()` marks from what the presenter set itself, `markChanged()` says something outside the fields changed and `reset()` starts a new draft. The marks are fields of the scope, `submitted` and `changed` the presenter's own state, so a navigation that fails gives them back. The scope's `error` stays an action's outcome; the WDC Store declares no form field, and none of its errors is a field's mark.

**Pages count from 1, days go as ISO text** ([ADR 0155](adr/0155-pages-count-from-1-where-a-person-reads-them.md), [ADR 0156](adr/0156-a-day-a-moment-and-a-time-travel-as-iso-text-typed-in-every-client.md)). A page in an address is written with `CubeIntent.setPageParameter(name, page)`, which leaves out the first, and read with `getParameterAsPage(name)`, the first for none and for a text that is no page, `Int.MAX_VALUE` for a number too large (the list then shows its last, as for any page past it): an address is the user's to type. The scope, the presenter and the Store's API count from 1 too, and only the repository's offset counts from 0 ([ADR 0166](adr/0166-the-purchases-api-counts-its-pages-from-1.md)); `PageCount(total, size)` (`framework-commons`) counts the pages without overflow, brings a page within them and gives its offset. A day, a moment and a time (`LocalDate`, `LocalDateTime`, `LocalTime`) are values of a scope, an event and an address, written as one ISO text each by `IsoText` (`framework-commons`): `FormParam.asDate`/`asDateTime`/`asTime` read an event's (a text that is no day is the client's mistake), `CubeIntent.setParameter(name, day)` and `getParameterAsDate(name, default)` an address's (a text that is no day gives the default). An instant is not one: the presenter gives the view its day in the application's zone (`app.timeZone`: the client's once told, the system's until then), as the Store's purchases and receipt do; the Store reads them again when the client's zone changes (`StoreApplication.clientLocaleChanged`).

**A password is an argument, never a field.** The login declares `val onEnter = eventOf2(1, FormParam.asString("p.userName"), FormParam.ciphered("p.password"))`: the remote client ciphers the password with the key of its connection, and `FormParam.ciphered` has the application decipher it (`CubeApplication.decipherClientValue`; only the remote host deciphers, any other application refuses, and a value that does not decipher is a `ClientInputException` too). It reaches the body as an argument, and no scope holds it. A local view passes what the user typed: `scope.onEnter(userName, password)`.

**A released presenter runs nothing.** The guard runs nothing once the presenter is released, even for a click that waited for its turn behind the navigation that let it go. The presenter also unbinds, when it is released, the events of its own scope it bound, so that a scope it does not own outright (the root presenter's, kept by the application) takes the bodies of the next presenter; a segment or a row is made by its presenter and goes with it. `bindUnguarded` binds a body with no guard and no republishing of the address (the remote browser's keep-alive). The codeless `action { … }`, `actionOf { … }` and `actionOf2 { … }` remain, for a guarded entry point no client fires (the answer of a load, a clock's tick).

### Dialogs

`Dialogs<M>` holds the application's confirmations and alerts: one on screen at a time, the others waiting in the order they were asked for. The application makes one, with where its scope goes — in the Store, a kept field of the root scope: `val dialogs = Dialogs<Message>(this) { rootScope.dialog = it }` (`StoreApplication`, `RootScope.dialog`). A presenter asks through it, naming itself:

```kotlin
app.dialogs.confirm(this, Message.cartRemoveQuestion(product = name)) { yes -> if (yes) onRemove(productId) }
app.dialogs.alert(this, AlertSeverity.SUCCESS, Message.productPriceChanged(product = name, price = text))
```

The scope on screen is a `ConfirmScope<M>` (`title`, optional; `message`; the actions `onYes` and `onNo`, remote events 1 and 2) or an `AlertScope<M>` (`severity`: `AlertSeverity.INFO`, `SUCCESS`, `WARNING` or `ERROR`; `title`, optional; `message`; the action `onClose`, remote event 1). `M` is the application's message type, as in `ScopeError<M>`. Their fields are set only by `Dialogs` (`internal set`). Without a title, the view uses its own text.

- **Asking does not wait.** The action that asks ends. The answer comes in a turn of its own, as the answer of a `Delivery` does, guarded as an action of the presenter that asked (a failure reaches its `onActionFailure`, the address is republished), after the dialog left the screen, so the answer may ask again.
- **A dialog goes with its screen.** A navigation accepted (Back included) takes away, unanswered, every dialog asked before it, even when the presenter that asked stays; the release of that presenter takes away its dialogs. A dialog asked inside a navigation comes once it is accepted (`afterCommit`); one that fails asks nothing.
- **An answer counts once.** An answer to a dialog no longer on screen (a double click, a stale view) is ignored. Closing a confirmation any other way than its buttons is no.

The Store confirms removing an item from the cart and signing out (which empties the cart), confirms a new price with the old and the new price and then tells it with a success alert, and shows a purchase refused because the prices changed as a warning alert. A test answers as the user would: `StoreApplicationMock.answer(yes)`, `closeAlert()`. See [ADR 0052](adr/0052-a-presenter-asks-and-tells-through-the-applications-dialogs.md).

### Segments

A piece of the screen without navigation of its own (a panel, a row of a list) gets **no presenter**: it is a smaller scope in a field of the owner's, with a view of its own, which declares its own events. The owner just creates it, binds its events and puts it in a field of its scope:

```kotlin
// HomePresenter
private val products = ProductsPanelScope()
private val purchases = PurchasesPanelScope()

init {
    products.onOpenProduct.bind { onOpenProduct(it) }
    purchases.onPageChange.bind { onPageChange(it) }
}
// in applyParameters: scope.productsPanel = products; scope.purchasesPanel = purchases
```

A change in a segment repaints its own view, not the owner's. A segment that leaves the screen (a cart row whose product was removed) is just taken out of the field or list; the rendering technology notices it when it redraws the owner's view. See [Segments — Panels without a Presenter](#segments--panels-without-a-presenter).

### Child presenters

**A piece with state of its own is a child presenter.** A segment has no state of its own: the owner fills it and binds its events. A tab with its own load, a picker several screens host or a card of a dashboard has state, loads and dialogs that do not belong in the owner, and is no destination either: switching tabs must not change the face. It is a `ChildPresenter` ([ADR 0128](adr/0128-a-child-presenter-takes-care-of-a-piece-with-state-of-its-own.md)), made by its owner, the presenter of a place or another child:

```kotlin
class RecordPresenter(app: MyApp) : AbstractCubePresenter<MyApp, RecordScope>(app, RecordScope()) {
    private var history: HistoryTab? = null

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        val tab = history?.takeUnless { it.isReleased } ?: HistoryTab(this).also { history = it } // its own scope, events and loads
        tab.show(intent.getParameterAsString("record")) // the tab's own method: it hands the child its part
        scope.tab = tab.scope
        // ...
    }
}

class HistoryTab(owner: RecordPresenter) : ChildPresenter<MyApp, RecordPresenter, HistoryScope>(owner, HistoryScope()) {
    fun show(recordId: String?) { /* starts its own load, a Delivery of its own */ }
}
```

The owner decides which children exist and which one is shown, and hands each its part; the view draws the child's scope as it draws a segment's. A child is released with its owner, its own children first, last made first, or earlier when the owner calls `releaseChild(child)` (after the commit, inside a navigation). The undo of a failed navigation releases the children it made, so an owner that keeps one in a field makes it again when it `isReleased`. A child's derived state is computed before its owner's, each with its own children first. A presenter with no children pays nothing for them: the list is made with the first one.

### Keys classes

The names a place reads from and writes to the `CubeIntent` live in **one keys class per place**, named after it (`RootKeys`, `OpenKeys`, `LoginKeys`, `RestrictedKeys`, `HomeKeys`, `CartKeys`, `ProductKeys`, `ReceiptKeys`), with typed properties, on the framework's `CubeKeys` (the application, the intent and `flip()`). **The keys class declares its place**: presenters never use a literal name, and navigate through the keys of the destination (`CartKeys(app).flip()`). A place with no names of its own still has its keys (`OpenKeys`, `RestrictedKeys`): they declare the place, read its slot and navigate to it, and they are where its names will go.

- **Each keys class declares its place**, in its companion, from the place of the keys it extends: `val PLACE = HomeKeys.PLACE.child("product", ::ProductPresenter)`; the root keys declare the root, `CubePlace.root("public") { app: StoreApplication -> RootPresenter(app) }` (so `OpenKeys` and `RestrictedKeys` declare `RootKeys.PLACE.child(...)`, and `LoginKeys` and `HomeKeys` hang from them). So the class tree is the place tree, by construction, and there is no separate table of places to keep in step. The application lists every place an address can name, by hand, in `StoreApplication.PLACES` (a place is created when its keys are first used; the list creates them all before the first navigation) and hands it to `CubeApplication(places)`, whose `flip(address)` resolves an address to its place by name (`placeOf`), or to the root (the root is in the list too: an address that names no place goes to the root, which goes on to the restricted area, and from there to the home or the login). `PlaceKeysTest` checks that each place is declared by one keys class, child of the place of the keys it extends, and that they are the places of the list.

- **A two-letter prefix per class, unique in the application.** Every name the class declares starts with it (`pr-id`), in a private table: `P` for parameters, which go in the address, and `A` for attributes, which don't. To create a name, look only at your own file. `PlaceKeysTest` checks that the prefixes are unique, that no name repeats among a class's parameters or among its attributes (a parameter and an attribute may share one: the intent keeps them apart), and that only the keys read or write the intent by name, always by a name of their tables, never a literal.
- **Inheritance is the place tree:** `RootKeys` → `OpenKeys` → `LoginKeys`, and `RootKeys` → `RestrictedKeys` → `HomeKeys` → `ProductKeys` (and `CartKeys`, `ReceiptKeys`). A name is declared once, in the keys of whoever publishes it, and the places below inherit it to read.
- **Guard places.** `OpenKeys` (`op`, place `open`) and `RestrictedKeys` (`rs`, place `restricted`) are the two areas of the WDC Store. Their presenters (`OpenPresenter`, `RestrictedPresenter`) have no scope and no view: they only decide, on every navigation that goes through them, whether the composition goes on, and the slot of the root passes through them untouched. `RestrictedPresenter` sends a user without a subject to the open area; `OpenPresenter` sends a signed-in user to the restricted area. Each, when it is the deepest step (a guard has no screen of its own), goes on to its area's screen: `HomeKeys` and `LoginKeys`. This is the only access control of the presentation: every restricted screen is below `restricted`. The screens' addresses did not change (`login`, `home`, …).
- **The one name reused on purpose is the composition slot.** Each level shows its scope in the slot it got (`showInParent`) and offers, under the same name, the slot of its content to the level below (`withParentSlot`). A reused presenter reads it on every `applyParameters`, because the parent may now offer another slot. It is the one read that throws: it never comes from the address, so a missing one is a mistake in the code (ADR 0108).
- **Validation is in the getter, which never throws.** The address is input from outside, so a getter returns a usable value or `null`: an id must be positive. A setter given the default or `null` removes the name from the address.
- **The address follows the state through `publishParameters`.** Each presenter publishes what it shows — the product publishes `pr-id`, the home publishes the purchases page (`hm-page`, counted from 1 and left out when it is the first page: [ADR 0155](adr/0155-pages-count-from-1-where-a-person-reads-them.md)) — and the address is rebuilt from them at the end of every navigation, asking them from the root down to the deepest, so a screen's parameters always come in the same order ([ADR 0145](adr/0145-the-parameters-of-an-address-come-in-the-order-of-the-path.md)). A change that is not a navigation, such as turning a page, calls `app.updateHistory()` so the address follows it; `applyParameters` reads the value back from the address.
- **Navigating starts from the state.** Without an intent, the keys start from `app.newIntent()`, which asks every live presenter what it shows: `ProductKeys(app).apply { productId = id }.flip()`.
- **An address may take the place of the current history entry.** `flipReplacing()` navigates as `flip()` does, and marks the address it publishes to replace the browser's current entry instead of adding one (`CubeApplication.replaceHistoryEntry()`, which a presenter that only changes a parameter it publishes, such as a tab, calls in its event). It suits a form that saves and opens the record it made, a dialog closed, a tab switched. The host that writes the address takes the mark once per publication (`takeHistoryReplacement()`, a `HistoryReplace`; `takeHistoryReplace()` for a host that replaces the current entry alone); a host with no history ignores it. In the WDC Store, the receipt after a purchase takes the place of the cart. See [ADR 0132](adr/0132-an-address-may-take-the-place-of-the-current-history-entry.md).
- **An address may take the place of the entries back to where a place began.** `flipReplacing(upTo)` also takes the place of the entries just before the current one whose place is under `upTo` (`CubeApplication.replaceHistoryEntries(upTo)`): a record deleted from a dialog over it, after its tabs or its pages, leaves none of its entries for Back. The address lands where the place began, or steps back onto the entry before it when it is that address (the list the record was opened from). The remote host sends the names of the places under `upTo` (`"uriReplaceUnder"`); the browser clients and the WDC Store's web hosts find the entries in the addresses each entry keeps (`history.state.trail`, the last 32), and `TestHost`'s `TestHistory` looks back over its own 32 entries before the current one at most, as a trail keeps them. While a step back is on its way, the newest address waits for it and is written where it lands. See [ADR 0144](adr/0144-an-address-may-take-the-place-of-the-entries-back-to-where-a-place-began.md).
- **An enum and a list's order go in the address by code** ([ADR 0151](adr/0151-a-lists-order-is-typed-terms-from-the-address-to-the-criteria.md)). The address is the user's to read, type and keep: `setParameter(name, constant)` writes a constant by its code, its name in lower camel case (`CUSTOMER_REVIEWS` → `customerReviews`), or the one an enum that implements `Coded` gives it (`DAYS_7("7d")`); `getParameterAsEnum<Type>(name, default)` reads it, a code no constant has being the default. `setSortParameter(name, terms)` writes a list's order by its terms' codes (`unitPrice:desc,name`), and `getParameterAsSort<Fields>(name, max)` reads it, dropping what does not read and a field met twice, and keeping at most `max`.
- **Redirecting from inside `applyParameters` uses the intent in transit**, as in `HomeKeys(app, intent).flip(); return false`, not a new intent: the presenter is not accepted yet, and a new intent would lose what the address brought. The WDC Store does this when an address has no usable id: it goes to the home.

```kotlin
class ProductKeys(app: StoreApplication, intent: CubeIntent? = null) : HomeKeys(app, intent, PLACE) {
    companion object {
        const val PREFIX = "pr"
        val PLACE: CubePlace = HomeKeys.PLACE.child("product", ::ProductPresenter)
    }

    private object P { const val PRODUCT_ID = "$PREFIX-id" }

    var productId: Long?
        get() = intent.getParameterAsLong(P.PRODUCT_ID)?.takeIf { it > 0 }
        set(value) = intent.setParameter(P.PRODUCT_ID, value?.takeIf { it > 0 })
}
```

### The views and their lifecycle

**The framework knows only scopes.** A presenter shows its scope; drawing it, and letting go of what drew it, is up to each rendering technology, which keeps its own catalog (scope class → view) and its own views. A nested scope is the slot: the parent keeps the child scope in a field (`content`, a panel, the rows of a list), nothing more. "View" is, in each technology, the element that draws a scope.

**Every scope leaves the screen because a field of its parent changed.** That change redraws the parent's view, and that is where the technology notices that a child is gone. There are two kinds of technology:

- **Views as functions of the scope** — Compose and the native web (React): the view is a composable / function component that receives the scope. `useScope(scope)` installs it as the scope's updater as it starts drawing (before it reads the scope, so no change is lost) and calls `clearUpdater` when it leaves the composition / unmounts. The technology itself drops what leaves, so nothing is released by hand. Each has a catalog of components (`ScopeComposables`, `ScopeComponents`) and a slot (`RenderSlot(scope)`) that finds the component of a scope. See [architecture-cube-compose.md](architecture-cube-compose.md).
- **Views as objects** — native iOS and Android, the remote React host (one view per scope on the client's screen). The application of each (`IosNativeStoreApplication`, `AndroidNativeStoreApplication`, `RemoteStoreApplication`) holds the catalog, the live views and `viewOf(scope)`, which creates the view the first time (a scope class with no view fails naming it), installs its updater (`scope.setUpdater(view.updater)`) and draws it once.

```kotlin
// IosNativeStoreApplication
private val catalog: Map<KClass<out Scope>, (Scope) -> AbstractViewIos<*>> = mapOf(
    CartScope::class to { CartViewIos(this, it as CartScope) },
    CartItemScope::class to { CartItemViewIos(this, it as CartItemScope) },
    // …
)
```

A view of the second kind asks for the views of the scopes it holds with its own `viewOf(scope)` while it draws (`contentSlot.sync(scope.content?.let(::viewOf))`). Each drawing records the views it asked for; afterwards, the children not asked for are dropped. Each view keeps its `children` and its `holders`, and is **released only when no view holds it**: it is marked released (repeats are ignored), takes its updater back (`scope.clearUpdater(updater)`, the same function), leaves the live map and the dirty set (`app.forgetView`), does the technology's own cleanup (the UIView leaves its superview, observers, retained targets; the remote client is told to drop it) and drops the children it held, in cascade. The cost follows the children that changed, with no global sweep, and a released view is never marked dirty or drawn again. So **every drawing asks for all the views it holds**, not only the ones that changed (the cart asks for its rows' views outside the "rows changed" guard). On the remote host, writing a scope is drawing it: the `viewIdOf` it passes to `Scope.write` asks for the children's views.

The presenter takes no part: it only puts scopes in fields and takes them out. Its `release()` stops what it listens to. The test doubles are a technology of their own (`StoreApplicationMock`: a `TestViews` of `framework-cube-test` and `viewOf`, without release).

### CubeApplication

Abstract base class that holds the global application state:

- **`places`**: the places an address can name, given to the constructor: exactly one root, and every place of its tree (two with the same name, no root or two, or a place of another tree, fail); `rootPlace` is the root
- **`presenterMap`**: `<Int, CubePresenter>` map of the active presenters (key = `Place.id`)
- **`lastPlace`**: last place navigated to (for deep-linking)
- **`navigation`**: reference to the navigation in progress (or `null` if none)
- **`flip(place, intent)`**, **`flip(address)`** and **`flip(intent)`**: build and run a navigation, which always walks the place's whole path from the root, so no guard on the way is left out; the navigation itself (`CubeNavigation`) is internal to the framework (an address or an intent is resolved by name with `placeOf`, an unknown name going to the root)
- **`commitComputedState()`**: runs every live presenter's; the rendering technology calls it once per paint cycle
- **`runAction(block)`**: runs a block as the application's only action in progress; the guarded actions go through it, and so does whatever else must not run in the middle of one (see [Actions](#actions))
- **`await(answer)`**: inside an action, waits for an answer another action gives, without holding the turn meanwhile
- **`afterCommit(effect)`**: runs an effect once the navigation in progress is accepted (at once when none runs); a navigation that fails never runs it (see Rollback)
- **`startOffTurn(call)`**: where the call of a `Delivery` runs, off the turn of the actions (a coroutine of the application's own on `Dispatchers.Default` by default; overridable); at most `MAX_DELIVERIES_RUNNING` (4) run at once (see Rollback)
- **`clientLocale`** and **`setClientLocale(told)`**: the language and the time zone of the application's client (`ClientLocale`, from `framework-commons`), unknown until told — a remote view's from its browser (the message's `locale`), a local view's from the device (the WDC Store's `useDeviceLocale`). A value told alone keeps the other; a change runs `clientLocaleChanged(previous)` as an action. The actions are sent with them, for what they show, never for what the client may do ([ADR 0133](adr/0133-the-client-tells-its-language-and-time-zone.md))
- **`clock`**, **`timeZone`** and **`today()`**: the application's "now", in its client's zone (the system's while the client tells none); `setClock(clock)` fixes the instant in a test, the zone always the client's (a test has the client tell another with `setClientLocale`), and the actions its presenters run in the process read the same clock (`LocalActionRunner(…, clock = { clock })`, [ADR 0154](adr/0154-an-action-run-in-the-process-reads-the-applications-clock.md))
- **`alertUnexpectedError(logger, message, e)`**: where the guard of an action sends a failure nobody handled (only logged by default)
- **`useHost(host)`** and **`clientAddress`**: an application whose client is elsewhere installs, once in its constructor, the one object that stands for it (`ClientHost`): from then on the client's hooks go to it — `startOffTurn`, the files the user chose (`requestClientFile`; a file a local view kept is still read here), `deliveriesSettled`, `decipherClientValue`, the two storages, `updateHistory` and the client's network address. Without a host each hook keeps its default, and an application may still override a hook itself; the host alone is told when an action gets its turn and gives it back (`turnTaken`, `turnGivenBack`); a second host is refused. A remote session's host is its support's `clientHost()` ([ADR 0136](adr/0136-the-client-is-one-host-and-the-framework-makes-the-remote-sessions.md)). An application under test installs a `TestHost` of `framework-cube-test`: the calls off the turn run at once or wait for the test, the history it publishes is recorded, each scope on show is written as the remote host would (one that could not go to a client fails the test), an answer that fails fails the action it waited for ([ADR 0199](adr/0199-an-answer-that-fails-fails-the-action-it-waited-for.md)), or the test, under `runTest`, when no action has the turn ([ADR 0200](adr/0200-a-failure-no-action-can-throw-fails-the-test.md)), and the clock and the locale are fixed ([ADR 0137](adr/0137-presenters-are-tested-on-a-test-host.md))
- **`clientSessionStore()`** and **`clientPersistentStore()`**: what the application keeps on the client (`ClientStorage`, from `framework-commons`) — the session's, gone when the client closes (the browser's tab, the app's process), and the persistent one, kept across runs, whose `secure()` view is for what must be ciphered at rest. Both open, and in memory unless the application gives others: each platform's entry point gives what fits it, and a remote view's are kept in the user's browser ([ADR 0056](adr/0056-what-the-application-keeps-on-the-client.md)). The WDC Store keeps the persistent sign-in's token in `clientPersistentStore().secure()` and the cart in `clientSessionStore()`

```kotlin
abstract class CubeApplication(places: List<CubePlace> = emptyList()) {
    val places: List<CubePlace>
    internal var presenterMap: MutableMap<Int, CubePresenter>
    internal var lastPlace: CubePlace?
    internal var navigation: CubeNavigation<*>?

    suspend fun flip(place: CubePlace, intent: CubeIntent = newIntent()): Boolean
    suspend fun flip(address: String): Boolean
    suspend fun flip(intent: CubeIntent): Boolean
    val rootPlace: CubePlace
    fun placeOf(name: String?): CubePlace
    suspend fun <T> runAction(block: suspend () -> T): T
    suspend fun <T> await(answer: Deferred<T>): T
    fun afterCommit(effect: () -> Unit)
    protected open fun startOffTurn(call: suspend () -> Unit)
    protected fun useHost(host: ClientHost)
    open val clientAddress: String?
    fun newIntent(): CubeIntent
    protected fun forEachPresenter(action: (CubePresenter) -> Unit)
    open fun release()
    open fun updateHistory()

    open fun clientSessionStore(): ClientStorage
    open fun clientPersistentStore(): ClientStorage

    open fun commitComputedState()
    open fun alertUnexpectedError(logger: Log, message: String, e: Throwable)
}
```

**The root of the place tree is a presenter like the others** (`CubePlace.root(name, factory)`) and the first step of every navigation: its `applyParameters` runs first, in the same redirect-marked context as any other (a navigation requested from in there is a redirect). `initialization` is `true` only the first time; `deepest` is `true` when the root is the target (`app.flip(app.rootPlace)`); `false` stops the navigation at the root. Being a presenter, the root has what every presenter has: a `Delivery`, a dialog it asks for, `isReleased`, and its place in the address. The WDC Store's root (`RootPresenter`, at `RootKeys.PLACE`) owns the page frame: it resumes the session on initialization (a new one from the persistent token of the last sign-in, if one is kept), goes on to the restricted area (`RestrictedKeys`, which then picks the home or the login) when the root itself is the target, and otherwise offers the slot of the first level (`RootKeys(app, intent).withParentSlot(contentSlot)`). Its scope is the application's `rootScope`, which a view layer binds before the first navigation ([ADR 0072](adr/0072-the-root-of-the-place-tree-is-a-presenter.md)).

### CubeNavigation

The navigation transaction orchestrator, internal to the framework: `CubeApplication.flip` makes one with the steps of the place's path, so no application can build a path that leaves a guard out. It manages two presenter maps and drives the `execute()` → `commit()` or `rollback()` flow.

---

## Internal Data Model

`CubeNavigation` keeps two internal maps, each with a well-defined role:

```mermaid
classDiagram
    class CubeNavigation {
        <<internal>>
        -curPresenterMap : Map~Int‚ CubePresenter~
        -newPresenterMap : MutableMap~Int‚ CubePresenter~
        -steps : List~CubePlace~
        -notInterrupted : Boolean
        +reflowCount : Int
        +journal : ScopeJournal
        +step(place) CubeNavigation
        +execute(intent) Boolean
        +interrupt()
        -commit(nextPresenters)
        -rollback(caught)
    }

    class curPresenterMap ["curPresenterMap\n─────────────────\nPresenters active BEFORE the navigation\n(read from app.presenterMap)"]
    class newPresenterMap ["newPresenterMap\n─────────────────\nPresenters CREATED during the navigation\n(never contains reused presenters)"]

    CubeNavigation --> curPresenterMap
    CubeNavigation --> newPresenterMap
```

**Core invariant:** the IDs in `newPresenterMap` **never collide** with those in `curPresenterMap`. A presenter is added to `newPresenterMap` only when both lookups (`curPresenterMap[id]` and `newPresenterMap[id]`) return `null`. If the presenter already existed, it is reused, with no insertion into `newPresenterMap`.

---

## Navigation Cycle — Step by Step

### 1. Building the Route

Navigation starts from the target place, whose path is the route:

```kotlin
app.flip(ProductKeys.PLACE, intent)
// steps through ProductKeys.PLACE.path:
//   RestrictedKeys.PLACE (id=3), HomeKeys.PLACE (id=4), ProductKeys.PLACE (id=6)
```

`flip` registers the places of the path as the steps, from the top level to the leaf. A navigation always walks the whole path, so every guard on the way (`RestrictedPresenter`) runs; the steps are internal to the framework. The ids in this document are the WDC Store's: places get ids in creation order, and `StoreApplication.PLACES` creates them in this order — `public` (the root) 0, `open` 1, `login` 2, `restricted` 3, `home` 4, `cart` 5, `product` 6, `receipt` 7. The root is always the first step.

### 2. Executing the Steps

`execute(intent)` first sets the intent's place to the target, the last step, and leaves it there: every presenter on the way reads where the navigation goes (`intent.toString()` is that address, and `intent.goesThrough(place)` says whether a place is on its path; ADR 0139). Then it iterates over the steps in the declared order, the root first. For each step:

```mermaid
flowchart TD
    START([For each Place in the route]) --> LOOKUP["Look up existing presenter:\ncurPresenterMap[place.id]\n?: newPresenterMap[place.id]"]
    LOOKUP --> FOUND{Found?}
    FOUND -->|Yes| REUSE["Reuse\ninitialize = false"]
    FOUND -->|No| CREATE["Create via factory\nnewPresenterMap[place.id] = new\ninitialize = true"]
    REUSE --> APPLY["applyParameters(intent, initialize, deepest)"]
    CREATE --> APPLY
    APPLY --> GOAHEAD{"Returned true\nand notInterrupted?"}
    GOAHEAD -->|yes| NEXT([Next step])
    GOAHEAD -->|no| INTERRUPTED{notInterrupted?}
    INTERRUPTED -->|true| STOP_PARTIAL(["Returned false: stop iterating\n— commit up to this step"])
    INTERRUPTED -->|false| STOP_INTERRUPT(["Navigation interrupted (a redirect)\n— NO commit: the redirect commits"])
```

The `deepest` parameter is `true` only for the last step of the route. A presenter that redirects returns `false` after the redirect has already run and interrupted this navigation, so that `false` does not commit anything.

### 3. Commit — Successful Navigation

When all steps complete without interruption:

```mermaid
flowchart TD
    C1["1 — Build the new map\nfinalMap[id] = presenter\nfor each accepted holder"] --> C2["2 — Swap it in at once\napp.presenterMap = finalMap"]
    C2 --> C3["3 — Release the left out (leaf-first)\nold and created ones not in finalMap\neach marked isReleased"]
    C3 --> C4["4 — Update application state\napp.lastPlace = last accepted step"]
    C4 --> C5["5 — Finish\nnavigationAccepted() (dialogs asked before it leave)\napp.updateHistory(), then the effects (afterCommit)\nthe slot given back (wakes a waiting request)"]
```

**Why swap before releasing?** A reader off the turn of the actions (a view, the answer of a `Delivery`) finds the old composition or the new one whole, never a mix, and a presenter being released already finds the new one in the application. The ones left out, old and created, go in a single release pass with global leaf-first ordering (descending IDs).

### 4. Rollback — Navigation Failure

If an exception occurs in `applyParameters()`, the composition from before comes back as it was, **without walking the places again** — no `applyParameters` runs on the way back, so no rule that depends on data (a guard) can lead elsewhere:

```mermaid
flowchart TD
    R1["1 — Release the created ones (leaf-first)\nreleasePresenters(newPresenterMap)\n(created only — originals are not affected)"] --> R2
    R2["2 — Undo the navigation's journal\nEvery scope field the navigation changed\ngets its first value back, in reverse order;\na repaint where it differs"] --> R3
    R3["3 — Finish\napp.updateHistory()\napp.navigation = null\nOriginal exception is rethrown"]
```

**Every presenter has a scope, and every scope belongs to its application.** `PresenterBase.scope` is not optional: a presenter is made with its scope, and one that shows nothing of its own — a guard — has an `EmptyScope`. An `AbstractPresenter` binds its scope to its application in its constructor (the root presenter too, whose scope in the Store is the application's `rootScope`); the navigation binds the scope of a presenter that implements `CubePresenter` itself when it creates it; a scope put in a field of a bound one — a segment, a row — is bound with it. Set a segment into its field before changing it: until then it is bound to nothing, and its changes are not recorded. A field goes to the journal of its own application's navigation: a change to another application's scopes is not recorded.

**The journal** (`ScopeJournal`) lives in the navigation: each navigation has one, and a redirect takes over the journal of the one it interrupts (`journal = current.journal` in `join()`), so a failure goes back to before the first navigation of the chain. While a navigation runs, each scope field of its application that changes, and each `state` of its presenters, keeps there the value it had first and the last one written; the field reaches it through its scope's application (`app.navigation`). A kept field (`keptProp`) never goes there. On failure, each field that still holds the last value written gets its first value back, in the reverse order of their first changes; a value equal to the current one asks for no repaint, as an assignment would not. A field written since with `setSilently` (what the user typed meanwhile) keeps that value. The journal is safe to write from another thread (a view's, a socket's), though a plain write from outside an action may fall in a navigation and be undone with it. A write from another thread is not refused, since a presenter's coroutine has no fixed thread and a field's setter cannot read the coroutine context ([ADR 0042](adr/0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md)).

**What has to be in a scope field, or in the presenter's own `state`, to be undone:** what a navigation changes in a presenter it reuses, and what a slot does. A presenter's plain `var` is not undone (the receipt keeps the purchase it shows in the receipt, in its scope, for that reason), and neither is a change made inside an object already assigned, nor state outside the scopes (the user signed in, the cart, what is kept between runs): an action that changes such state and then navigates puts it right itself when the navigation fails (the login undoes the sign-in; the cart syncs its rows before going to the home). A field does not know who changes it, so a change made to the application's scopes during the navigation by something else than the navigation is undone too; work started from outside an action (a timer) runs as an action of the application (`StoreApplication.launchAction`), so it never falls in the middle of a navigation.

**What lives outside the fields waits for the commit.** A navigation that starts or stops something outside the scope fields — a timer, a subscription, a load whose answer comes later — does it with `app.afterCommit { … }`. The effect runs once the navigation is accepted: after the presenters left out are released and the history is written, in the order they were asked for, before the slot is given back (a waiting navigation starts after them); nothing they set is undone, and an effect asked for by an effect runs at once. A navigation that fails never runs them; a redirect inherits them; a release on the way back runs its effects at once. A failure of an effect does not stop the others and reaches the caller with the composition kept. In the Store, the cart swaps its message timer this way. Other rules stay: the token of a load comes from a counter that never goes back; an action that resumes after `await` rereads what it depends on.

**A load can run off the turn: a `Delivery`.** A load inside an action or a navigation holds the turn: the other actions, Back and the end of the navigation wait for it. A presenter (`AbstractPresenter`) makes a `Delivery<T>` once, in a field, with what to do with the answer and, optionally, with a failure (`delivery(failed) { done }`), and starts it as often as the screen needs (`purchasesLoad.start { actions.run(PurchasesPageQuery(page, size)) }`). The call runs off the turn of the actions (`CubeApplication.startOffTurn`, overridable; by default a coroutine of the application's own on `Dispatchers.Default`, cancelled by `release()`), at most `CubeApplication.MAX_DELIVERIES_RUNNING` (4) of one application at once. Its answer then waits for a turn of its own and is applied as an action is — guarded (by default a failure goes to `onActionFailure`), the address republished — and only when it is still wanted: a start inside a navigation runs once the navigation is accepted (`afterCommit`), so a failed navigation starts nothing; a later start, or `cancel()`, makes the earlier answers stale (a counter that only goes up), inside a navigation once it is accepted, so a failed one leaves a load on its way wanted, and of several there only the last counts ([ADR 0201](adr/0201-a-failed-navigation-leaves-a-load-on-its-way.md)), and on the way back of a failed one a start or a cancel does nothing ([ADR 0203](adr/0203-the-way-back-of-a-failed-navigation-gives-up-no-load.md)); no answer is applied once the presenter is released (`AbstractPresenter.isReleased`, set by the navigation or the application that lets it go). What the call needs of the screen is read when it is started, not inside the call. In the Store, the Home loads its products and its pages of purchases this way; `StoreApplication` runs the calls on `presenterScope`, the remote host (`RemoteStoreApplication`) on `Dispatchers.IO`, and the tests' application (`StoreApplicationMock`) at once. The application counts the calls on their way (`deliveriesPending`) and calls `deliveriesSettled()` when none is left, which a remote host uses to tell its client that more of the screen is coming, so the client holds the screen until they come ([ADR 0051](adr/0051-a-remote-client-holds-a-navigation-until-its-loads-come.md)). A load that only completes the screen is marked where it is made (`delivery { … }.complementary()`) and is not counted: the screen is drawn without waiting for it. The Home's purchase history is complementary; its products are not ([ADR 0055](adr/0055-a-load-the-screen-does-not-need-is-complementary.md)). See [ADR 0050](adr/0050-a-load-runs-off-the-turn-of-the-actions.md).

**A long load can report how far it got.** A delivery made with `reporting` (`delivery<String> { … }.reporting<Int> { scope.rowsDone = it }`) answers a `Delivery.Reporting`, whose call gets a `Delivery.Progress`: `report(value)` hands the value to the presenter in a turn of its own, guarded as the answer is — not for a start no longer the last, not after the answer, not for a released presenter. Reports that come faster than their turns are merged, the newest wins: at most one turn waits for a call's reports at a time. `progress.wanted` turns `false` once the call is stale (a later start or `cancel()`, inside a navigation once it is accepted, the answer, the release), so a long call can stop early. A report settles nothing: a counted delivery stays pending until its answer, and the last report may come after it and not be shown, so a screen shows the end from the answer. See [ADR 0131](adr/0131-a-load-reports-how-far-it-got.md).

<a id="a-plain-field-or-state"></a>**A plain field or `state`?** The journal is written when a field of a scope, or a `state` of a presenter, is set: the first time a navigation changes it, the value it had is kept. An assignment to a plain `var` calls nothing, so the framework neither sees it nor can undo it. A presenter that stays on the path is reused, and its `applyParameters` runs again with the new address. This one remembers which customer it loaded, in a plain `var`:

```kotlin
private var loadedFor: Long? = null                      // wrong: a failed navigation leaves it changed

override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
    val id = CustomerKeys(app, intent).customerId
    if (id != loadedFor) {
        loadedFor = id
        scope.customer = null
        load.start { app.actions.run(CustomerQuery(id)).customer }
    }
    return true
}
```

The screen shows customer 1, the user goes to customer 2, and a presenter further down the path fails:

| After the failure | `scope.customer` | `loadedFor` |
|---|---|---|
| A plain `var` | customer 1 | **2** |
| `by state(null)` | customer 1 | 1 |

With the plain `var`, the next trip to customer 2 finds it "loaded already": nothing is fetched, and the screen keeps customer 1 under customer 2's address. The property is the presenter's own state, read and set as any other: `private var loadedFor: Long? by state(null)`. It is no field of the scope: it goes to no client, a change to it draws nothing, and it may hold anything ([ADR 0198](adr/0198-what-a-presenter-keeps-for-itself-is-its-own-state.md)).

| The property | Use |
|---|---|
| Changed by `applyParameters`, or by what it calls, and read later | `by state(initial)`, or a field of the scope when the view reads it |
| Given once and never changed: a service, a `Delivery`, a slot | A plain `val` |
| Meant not to come back: the counter that gives a load's token | A plain `var` that only goes up |
| A timer, a listener, a subscription | A plain `var`, changed inside `app.afterCommit { … }`: giving the reference back would not start again what was stopped |

**The undo probe** (`UndoProbe`, JVM, for tests) checks these rules on the normal path: installed on an application, it tries each navigation that starts with no other one running, fails it at its last moment, and compares by reflection what the live presenters hold before and after — their fields, the scopes' fields (kept ones left out), collections, objects of the application's own classes. What did not come back is reported (`differences`, `assertUndoable()`): a private field a reused presenter changed, a value changed in place, a timer stopped outside `afterCommit`. Each navigation runs twice, so use it with services that allow it. The trial publishes no address: the history under a probe is the one without it ([ADR 0201](adr/0201-a-failed-navigation-leaves-a-load-on-its-way.md)).

Any `Throwable` from `applyParameters()` of a navigation that was not interrupted takes this path, an `Error` included: the created presenters are released, the journal undone and the slot given back — also when one of these fails — before it is thrown again. A first navigation that fails leaves the next one as the first: the application's `applyParameters` gets `initialization` again. A failure once the commit started (the release of the presenters left out, the history, an effect) does not undo anything: the new composition stands, the slot is given back, and the failure is thrown. See [ADR 0040](adr/0040-a-failed-navigation-is-undone-not-walked-back.md) and [ADR 0042](adr/0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md).

**A navigation the application starts on its own** — the first one of an entry point, an address change, the way to the login after a lost session — goes through `StoreApplication.launchNavigation { }`, which runs it as an action of the application and shows a failure as the unexpected-error alert. A bare `presenterScope.launch` does not run as an action — it may navigate in the middle of one in progress —, though its failure still reaches the scope's handler, which shows the same alert.

---

## Interruption and Redirect

### The Problem

During `applyParameters()`, a presenter may decide the user must be redirected to another screen. Classic example: the guard of the restricted area, when there is no signed-in user:

```kotlin
class RestrictedPresenter(override val app: StoreApplication) : CubePresenter {
    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        if (app.subject == null) {
            // Unauthenticated user — redirect to the open area, with the intent in transit
            OpenKeys(app, intent).flip()  // ← calls app.flip() internally
            return false
        }
        if (deepest) {
            HomeKeys(app, intent).flip()  // a guard has no screen of its own: go on to the home
            return false
        }
        return true
    }
}
```

The `OpenKeys(app, intent).flip()` call starts a navigation (`app.flip`) **from inside** the execution of another navigation. This creates a **recursion**: the current navigation must be interrupted and a new one must take over, without losing the presenters already created. `OpenPresenter` does the same on its side: with no user, and as the deepest step, it redirects again, to `LoginKeys`.

### The Solution — Presenter Migration

Making a navigation decides nothing. What to do with a navigation in progress is decided by `execute()`, which
runs each `applyParameters` with its own navigation marked in the coroutine context. That way it knows where the
request came from:

```kotlin
// CubeNavigation.join(), called at the start of execute() (simplified)
val current = app.navigation
when {
    current == null -> app.startNavigation(this)                    // none in progress: start
    currentCoroutineContext()[Marker]?.navigation === current -> {   // from inside: it is a redirect
        if (current.reflowCount > 10) throw IllegalStateException("Navigation recursion detected")
        current.interrupt()                                          // (1) the current one stops
        reflowCount = current.reflowCount + 1
        journal = current.journal                                    // (2) takes over its journal
        newPresenterMap.putAll(current.newPresenterMap)              //     and inherits what it created
        app.replaceNavigation(this)
    }
    else -> { /* app.waitingNavigation = this; await the current one */ } // from outside: see below
}
```

The **migration** (`putAll`) transfers the created presenters to the new context. This guarantees that:

- If the new navigation **reuses** a presenter created by the interrupted one, it is found via `newPresenterMap[id]` and is not created again
- If the new navigation **does not use** the presenter, it is released in the new navigation's commit or rollback
- **No created presenter is forgotten**: `release()` is guaranteed

### Request from outside during a navigation

The guarded actions, and the navigations started with `launchNavigation`, run one at a time: a click during a slow
load waits for the action in progress. A navigation asked for outside an action — in a coroutine launched bare on
`presenterScope`, or in an application that navigates without that lock — can still arrive while one is in
progress: `presenterScope` is serial, but a suspended `applyParameters` (its I/O) lets other coroutines in. Such a
request calls `flip` **outside** the context of the navigation in progress, and **waits** for
it (with its redirects) to finish, instead of interrupting it:

- only the latest request waits; an earlier one gives up and its `execute` returns `false`;
- if the current navigation fails, the waiting request also gives up (`false`);
- that is why several requests during a load do not count toward the 10-redirect limit.

A presenter that launches another coroutine to navigate and waits for it inside its own `applyParameters` would end up
waiting for itself: navigate directly, from inside `applyParameters`, which is a redirect.

### `false` in applyParameters

`false` means the presenter was accepted, but composition stops at it: the visited levels are committed, and the
**current place** (`lastPlace`, what history and the deep link show) is this presenter's, not the last step of the
route, which was never visited.

### Detailed Flow of an Interruption

Consider the scenario: an address of a product with no signed-in user, `RESTRICTED → HOME → PRODUCT`. `RESTRICTED` redirects to `OPEN`, and `OPEN`, the deepest step of that navigation, redirects to `LOGIN` — two chained interruptions. The root presenter is the first step of each.

```mermaid
sequenceDiagram
    box rgb(220,235,250) Navigation A: RESTRICTED → HOME → PRODUCT
        participant NavA as Nav A (execute)
    end
    participant App as StoreApplication
    participant Root as RootPresenter (root)
    participant Rs as RestrictedPresenter
    box rgb(235,250,220) Navigation B: OPEN
        participant NavB as Nav B (execute)
    end
    participant Op as OpenPresenter
    box rgb(250,240,220) Navigation C: OPEN → LOGIN
        participant NavC as Nav C (execute)
    end
    participant Login as LoginPresenter

    Note over NavA: The root first (the page load: its first navigation)
    NavA->>Root: applyParameters(init=true, deepest=false)
    Note over Root: restores the session (no subject)
    Root-->>NavA: true ✓ (offers the content slot)

    Note over NavA: Step RESTRICTED (id=3) — does not exist, create
    NavA->>NavA: newPresenterMap[3] = new RestrictedPresenter
    NavA->>Rs: applyParameters(init=true, deepest=false)

    Note over Rs: subject == null → redirect!
    Rs->>App: OpenKeys(app, intent).flip() — Nav A in progress
    App->>NavA: interrupt() → notInterrupted = false
    App->>NavB: creates Nav B (reflowCount = 2)
    App->>NavB: newPresenterMap.putAll(NavA.newPresenterMap)
    Note over NavB: Inherits {0: Root, 3: Restricted}

    NavB->>Root: applyParameters(init=false, deepest=false)
    Root-->>NavB: true ✓

    Note over NavB: Step OPEN (id=1) — does not exist, create
    NavB->>NavB: newPresenterMap[1] = new OpenPresenter
    NavB->>Op: applyParameters(init=true, deepest=true)

    Note over Op: deepest → go on to the login
    Op->>App: LoginKeys(app, intent).flip() — Nav B in progress
    App->>NavB: interrupt()
    App->>NavC: creates Nav C (reflowCount = 3)
    Note over NavC: Inherits {0: Root, 3: Restricted, 1: Open}

    NavC->>Root: applyParameters(init=false, deepest=false)
    Root-->>NavC: true ✓
    Note over NavC: Step OPEN (id=1) — found in newPresenterMap
    NavC->>Op: applyParameters(init=false, deepest=false)
    Op-->>NavC: true ✓
    Note over NavC: Step LOGIN (id=2) — does not exist, create
    NavC->>Login: applyParameters(init=true, deepest=true)
    Login-->>NavC: true ✓

    Note over NavC: commit()
    NavC->>NavC: finalMap = {0: Root, 1: Open, 2: Login}
    NavC->>NavC: Remaining: newPresenterMap = {3: Restricted}
    NavC->>Rs: release() ← inherited, not accepted
    NavC->>App: presenterMap = finalMap
    NavC->>App: updateHistory()

    Note over NavB: Return from the redirect
    Op-->>NavB: false
    Note over NavB: notInterrupted == false → STOP
    Note over NavA: Return from the redirect
    Rs-->>NavA: false
    Note over NavA: notInterrupted == false → STOP
    Note over NavA: No commit or rollback (Nav C already finished)
```

### Chained Interruptions

The mechanism supports multiple chained interruptions. If navigation B is interrupted by a navigation C, the presenters created by A and B that were in B's `newPresenterMap` are migrated to C:

```mermaid
flowchart LR
    A["Nav A\ncreates P₁"] -->|interrupted\nreflowCount=1| B["Nav B\ninherits P₁, creates P₂"]
    B -->|interrupted\nreflowCount=2| C["Nav C\ninherits P₁ and P₂, creates P₃"]
    C --> D{commit or rollback?}
    D -->|commit| E["Accepted ones stay in finalMap\nnon-accepted P₁, P₂, P₃ → release()"]
    D -->|rollback| F["All created → release()\nP₁, P₂, P₃"]
```

`reflowCount` is incremented at each level to detect infinite loops.

---

## Mechanism Guarantees

| Guarantee | How it is implemented |
|----------|-------------------|
| **Every created presenter will have `release()` called** | `newPresenterMap` only contains created presenters. On commit, the non-accepted ones are released. On rollback, all are released. On interruption, they are migrated to the next navigation. |
| **No presenter is released twice** | IDs in `newPresenterMap` never collide with `curPresenterMap`. Reused presenters do not enter `newPresenterMap`. |
| **The original state can be restored** | The navigation's journal keeps the first value of each scope field the navigation changed. On rollback, each field gets it back; no presenter is applied again. |
| **Navigation is atomic** | Either all accepted steps enter `finalMap` (commit), or the presenter map, the scope fields and the presenters' own state (`state`) are as before (rollback); a presenter's plain `var`s and state outside the scopes are not given back — that is the action's to put right. A failure after the commit started (a release, the history) leaves the new composition. |
| **Release is leaf-first** | `releasePresenters()` sorts IDs in descending order. Children (higher IDs) are released before parents (lower IDs). |
| **Recursion is bounded** | `reflowCount > 10` throws `IllegalStateException`, checked before the navigation in progress is interrupted; the navigation rolls back and gives its slot back. |
| **History is updated** | `updateHistory()` is called on both commit and rollback (in the `finally` block). |

---

## Release Order — Leaf-First

The `releasePresenters()` function always releases presenters in **descending ID** order:

```kotlin
private fun releasePresenters(presenterMap: MutableMap<Int, CubePresenter>) {
    val presenterIds = presenterMap.keys.sortedDescending().toList()
    for (presenterId in presenterIds) {
        val presenter = presenterMap.remove(presenterId)
        presenter?.release()
    }
}
```

This guarantees that children (leaves, higher IDs) are released before parents (root, lower IDs), respecting the dependency hierarchy. A child presenter may depend on the parent's resources, so the parent must be the last to be released. Each presenter released this way first releases its own child presenters ([Child presenters](#child-presenters)), last made first.

**Example:** If the active route was `RESTRICTED(3) → HOME(4) → PRODUCT(6)` and a new navigation goes to `OPEN(1) → LOGIN(2)` (the user signed out), the `RESTRICTED(3)`, `HOME(4)` and `PRODUCT(6)` presenters must be released. The order is: `PRODUCT(6)` first, then `HOME(4)`, then `RESTRICTED(3)`.

---

## Protection Against Infinite Recursion

If a presenter always redirects during `applyParameters()`, an infinite loop of interruptions can arise. The framework guards against this with `reflowCount`:

```mermaid
flowchart TD
    N1["Nav₁ — reflowCount = 1"] -->|interrupted| N2["Nav₂ — reflowCount = 2"]
    N2 -->|interrupted| N3["Nav₃ — reflowCount = 3"]
    N3 -->|...| N10["Nav₁₀ — reflowCount = 10"]
    N10 -->|interrupted| N11["Nav₁₁ — reflowCount = 11"]
    N11 -->|"redirects again:\nreflowCount > 10"| ERR(["IllegalStateException\nNavigation recursion detected"])

    style ERR fill:#e53935,color:#fff
```

A navigation may be redirected ten times in a row; the eleventh redirect is refused, before the navigation in progress is interrupted, so that one is still whole: it rolls back — the created presenters released, the scope fields given back, the slot given back — and the `IllegalStateException` reaches whoever asked for the first navigation. The limit is enough for legitimate chained redirects, and it detects infinite-loop bugs before they cause a stack overflow.

---

## Complete Scenarios

### Normal Navigation with Reuse

Initial state: `presenterMap = {0: RootPresenter, 3: RestrictedPresenter, 4: HomePresenter}`
Navigation: `RESTRICTED(3) → HOME(4) → PRODUCT(6)`

```mermaid
sequenceDiagram
    participant Nav as CubeNavigation
    participant App as StoreApplication
    participant Root as RootPresenter (root)
    participant Rs as Restricted (id=3)
    participant Home as Home (id=4)
    participant Prod as Product (id=6)

    Note over Nav: Initial state: {0: Root, 3: Restricted, 4: Home}

    Nav->>Root: applyParameters(init=false, deepest=false)
    Root-->>Nav: true ✓

    Nav->>Rs: applyParameters() — reused
    Rs-->>Nav: true ✓ (there is a subject)

    Nav->>Home: applyParameters() — reused
    Home-->>Nav: true ✓

    Note over Nav: Product(6) does not exist → create
    Nav->>Prod: applyParameters(init=true, deepest=true)
    Prod-->>Nav: true ✓

    Note over Nav: commit()
    Nav->>App: presenterMap = {0: Root, 3: Restricted, 4: Home, 6: Product}
    Note over Nav: Nothing to release (all accepted)
    Nav->>App: updateHistory()
```

### Redirect during Navigation

Initial state: `presenterMap = {0: RootPresenter, 1: OpenPresenter, 2: LoginPresenter}`
Navigation A: `RESTRICTED(3) → HOME(4)`, but RESTRICTED redirects to `OPEN(1)`, which, as the deepest step, redirects to `OPEN(1) → LOGIN(2)`

```mermaid
sequenceDiagram
    participant NavA as Nav A
    participant NavB as Nav B
    participant NavC as Nav C
    participant App as StoreApplication
    participant Root as RootPresenter (root)
    participant Op as Open (id=1)
    participant Login as Login (id=2)
    participant Rs as Restricted (id=3)

    Note over NavA: Initial state: {0: Root, 1: Open, 2: Login}

    NavA->>Root: applyParameters(init=false, deepest=false)
    Root-->>NavA: true ✓

    Note over NavA: Restricted(3) does not exist → create
    NavA->>Rs: applyParameters(init=true)
    Note over Rs: subject == null → redirect!
    Rs->>App: flip() → interruption
    App->>NavA: interrupt()
    App->>NavB: creates Nav B + migrates {0: Root, 3: Restricted}

    NavB->>Root: applyParameters(init=false, deepest=false)
    Root-->>NavB: true ✓
    NavB->>Op: applyParameters(deepest=true) — reused
    Note over Op: deepest → redirect to the login
    Op->>App: flip() → interruption
    App->>NavB: interrupt()
    App->>NavC: creates Nav C + migrates {0: Root, 3: Restricted}

    NavC->>Root: applyParameters(init=false, deepest=false)
    Root-->>NavC: true ✓
    NavC->>Op: applyParameters() — reused
    Op-->>NavC: true ✓
    NavC->>Login: applyParameters(deepest=true) — reused
    Login-->>NavC: true ✓

    Note over NavC: commit()
    NavC->>NavC: finalMap = {0: Root, 1: Open, 2: Login}
    NavC->>Rs: release() ← inherited, not accepted ✓
    NavC->>App: presenterMap = {0: Root, 1: Open, 2: Login}
    NavC->>App: updateHistory()

    Note over NavB: notInterrupted=false → STOP
    Note over NavA: notInterrupted=false → STOP
```

### Rollback after an Exception

Initial state: `presenterMap = {0: RootPresenter, 3: RestrictedPresenter, 4: HomePresenter}`
Navigation: `RESTRICTED(3) → HOME(4) → CART(5)`, but CART throws an exception

```mermaid
sequenceDiagram
    participant Nav as CubeNavigation
    participant App as StoreApplication
    participant Root as RootPresenter (root)
    participant Rs as Restricted (id=3)
    participant Home as Home (id=4)
    participant Cart as Cart (id=5)

    Note over Nav: Initial state: {0: Root, 3: Restricted, 4: Home}

    Nav->>Root: applyParameters(init=false, deepest=false)
    Root-->>Nav: true ✓
    Nav->>Rs: applyParameters() — reused
    Rs-->>Nav: true ✓
    Nav->>Home: applyParameters() — reused
    Home-->>Nav: true ✓

    Note over Nav: Cart(5) does not exist → create
    Nav->>Cart: applyParameters(init=true, deepest=true)
    Cart--xNav: RuntimeException!

    Note over Nav: rollback()
    Nav->>Cart: release() ✓
    Note over Nav: journal undone: every changed scope field back as it was
    Note over Nav: no applyParameters on the way back
    Nav->>App: updateHistory()
    Nav->>App: navigation = null
    Note over Nav: RuntimeException rethrown
    Note over App: presenterMap unchanged = {0: Root, 3: Restricted, 4: Home}
```

---

## Suspend and Coroutines in Cube MVP

Cube MVP uses **Kotlin coroutines** as its concurrency mechanism. Which methods are `suspend` and which are synchronous follows one fundamental rule: **suspend marks operations that cross I/O or navigation boundaries; scope mutation and view notification are always synchronous.**

### The Execution Model

The architecture defines two complementary execution "worlds":

```mermaid
flowchart LR
    subgraph SYNC["Synchronous World"]
        direction TB
        S1["scope.x = value"]
        S2["scope updater"]
        S3["view marked dirty"]
        S4["ScopeSlot.setScope()"]
        S5["release()"]
        S1 --> S2 --> S3
    end

    subgraph SUSPEND["Suspend World"]
        direction TB
        A1["applyParameters()"]
        A2["XxxKeys(app).flip()"]
        A3["repository.fetch()"]
        A4["scope.onBuy() (action)"]
        A5["cart.commit()"]
        A1 --> A2
        A3 --> A4
    end

    SUSPEND -->|"after await\nmutates the scope"| SYNC
    SYNC -->|"UI event\nvia safeCall"| SUSPEND

    style SYNC fill:#e8f5e9,stroke:#2e7d32
    style SUSPEND fill:#e3f2fd,stroke:#1565c0
```

**Principle:** suspend code **never mutates state directly in the view**. It does the I/O, gets the data, and then mutates the presenter's `scope`, synchronously; the scope asks for the repaint.

### The presenterScope — Serializing Actions

`StoreApplication` defines a `CoroutineScope` with parallelism limited to 1:

```kotlin
val presenterScope = CoroutineScope(
    SupervisorJob() +
        Dispatchers.Default.limitedParallelism(1) +
        CoroutineExceptionHandler { _, failure -> alertUnexpectedError(LOG, "Unexpected error", failure) },
)
```

One thread at a time runs the presenters, so no two pieces of presenter code ever run at the same moment; and the guarded actions go one after the other even when one of them suspends on I/O (`CubeApplication.runAction`, see [Actions](#actions)). Together they guarantee that **all presenter actions run serially**, with no lock in the presenters' code. The `SupervisorJob` keeps one failing coroutine from cancelling the scope (nothing launched in it would run again), and the handler shows a failure nobody caught as the unexpected-error alert ([ADR 0029](adr/0029-a-failed-navigation-ends-before-what-follows-it.md)):

```mermaid
sequenceDiagram
    participant UI as UI Thread
    participant Q as presenterScope (serial)
    participant IO as Network/Disk

    UI->>Q: safeCall → scope.onBuy()
    Note right of Q: Action queued

    UI->>Q: safeCall → scope.onOpenCart()
    Note right of Q: Waits for the previous one

    activate Q
    Q->>IO: cart.commit() — suspend
    IO-->>Q: result
    Q->>Q: scope.x = ... (synchronous, asks for the repaint)
    deactivate Q

    activate Q
    Note over Q: Now runs onOpenCart()
    Q->>IO: CartKeys(app).flip() → execute()
    IO-->>Q: navigation complete
    deactivate Q
```

**Practical consequence:** developers can write presenters as if they were single-threaded, reading and writing `scope` without concurrency concerns.

### The Suspend / Synchronous Boundary

The table below summarizes which framework operations are `suspend` and which are synchronous:

| Operation | Suspend? | Why |
|----------|:--------:|---------|
| `scope.field = value` | ❌ | Plain in-memory assignment |
| `scope.touch(scope::field)` | ❌ | Stamps one of the scope's own fields and calls its updater (synchronous); a field of another scope is refused |
| `scope.changed()` | ❌ | Calls the scope's updater (synchronous) |
| The updater (a view's `update()`) | ❌ | Only marks dirty / recomposes |
| `ScopeSlot.setScope(scope)` | ❌ | Hands the scope to the parent's slot (assignment) |
| `viewOf(scope)` | ❌ | Creates (once) or returns the view of a scope, in a technology that keeps view objects (iOS, Android, remote host) |
| `release()` | ❌ | Frees local resources |
| `commitComputedState()` | ❌ | Synchronous derived computation |
| `CubeNavigation.execute()` | ✅ | Calls each presenter's `applyParameters()` |
| `CubePresenter.applyParameters()` | ✅ | May load data for its scope and segments (I/O), or redirect |
| `Action` / `ActionOf` / `ActionOf2` / `ActionOf3` `invoke` | ✅ | Runs the guarded body, which may do I/O or navigate |
| `XxxKeys(app).flip()` | ✅ | Calls `app.flip(place)` |
| `repository.fetch/insert/update()` | ✅ | Network or database access |
| Actions of the server (`app.actions.run(ProductQuery(id))`, `CartManager.commit(app.actions)`) | ✅ | Reach the server: in process (remote views) or over HTTP |
| Action bodies with I/O (`onBuy()`) | ✅ | Run the server's actions or navigate |
| Action bodies without I/O (`onModifyQuantity()`) | ❌ | Only mutate the scope (the action field itself is still `suspend`) |

### The safeCall Pattern — Bridge between View and Presenter

The view layer **never calls suspend functions directly**. It uses the `safeCall` pattern to dispatch actions on the `presenterScope`:

```mermaid
sequenceDiagram
    participant User as User
    participant View as View (UI thread)
    participant Safe as safeCall
    participant Scope as presenterScope
    participant Pres as Presenter
    participant Repo as Repository (I/O)

    User->>View: click on the "Checkout" button
    View->>Safe: safeCall → scope.onBuy()
    Safe->>Scope: launch → action()
    Note over View: UI thread freed immediately

    activate Scope
    Scope->>Pres: guarded body onBuy()
    Pres->>Repo: cart.commit(subject) — suspend
    Repo-->>Pres: purchaseId
    Pres->>Pres: ReceiptKeys(app).flip()
    Pres->>Pres: app.updateHistory() (guard)
    Note over Scope: flush() — commitComputedState(), then the dirty views
    deactivate Scope
```

Compose and the native web have a top-level `safeCall` in their bridge, both the same way; `AbstractViewIos` and `AbstractViewAndroid` have `safeAction(context) { … }`, which launches on `app.presenterScope` with the same `catch` and no flush of its own:

```kotlin
// Compose (ViewUpdateScheduler.safeCall)
internal fun safeCall(action: suspend () -> Unit) {
    val app = app
    app.presenterScope.launch {
        try {
            action()
        } catch (e: Exception) {
            app.alertUnexpectedError(LOG, "Unexpected error", e)
        } finally {
            flush()  // commitComputedState(), then the dirty views
        }
    }
}
```

The actions already have their own guard, so the `catch` here only sees failures of the view's own code.

**In practice, in the view:**

```kotlin
// Compose
Button(onClick = { safeCall { scope.onBuy() } }) { Text("Checkout") }

// Native Android (iOS calls the same safeAction from its target's method)
setOnClickListener { safeAction("buy") { scope.onBuy() } }

// Native Web (React/MUI via Kotlin/JS), products panel
onClick = { safeCall { scope.onOpenProduct(productId) } }
```

### Presenter Lifecycle and Suspend

`applyParameters()` is the only lifecycle method that is `suspend`. This lets presenters do asynchronous work during navigation:

```mermaid
flowchart TD
    subgraph "CubeNavigation.execute() — SUSPEND"
        direction TB
        E1["For each step in the route"]
        E2["presenter.applyParameters() — SUSPEND"]
        E3{Returned true?}
        E4["Next step"]
        E5["commit() — SYNC"]

        E1 --> E2 --> E3
        E3 -->|yes| E4 --> E1
        E3 -->|no| E5
    end

    subgraph "Inside applyParameters() — SUSPEND"
        direction TB
        AP1["Read intent parameters — SYNC"]
        AP4["Load data — SUSPEND"]
        AP5["Mutate the scope (and its segments) — SYNC"]
        AP7["Hand the scope to the parent's slot — SYNC"]

        AP1 --> AP4 --> AP5 --> AP7
    end

    E2 -.-> AP1
```

**Concrete example — ReceiptPresenter:**

```kotlin
override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
    val keys = ReceiptKeys(app, intent)
    val pPurchaseId = keys.purchaseId ?: purchaseId ?: run {
        HomeKeys(app, intent).flip()  // no usable id in the address: redirect, with the intent in transit
        return false
    }

    scope.notifySuccess = keys.purchaseMade

    // (1) Load data from the server — SUSPEND (I/O)
    if (scope.receipt == null || pPurchaseId != purchaseId) {
        val receipt = loadReceipt(pPurchaseId)  // ← suspend
        purchaseId = pPurchaseId
        scope.receipt = receipt   // ← sync: mutates the scope, which asks the view to repaint
    }

    // (2) Hand the scope to the parent — SYNC. The slot is read on every call: a reused presenter goes where its
    // parent puts it now, which may differ from where it was first put. No view here: the parent's view draws
    // the scope, with the view its layer has for it.
    keys.showInParent(scope)
    return true
}
```

### Segments — Panels without a Presenter

A panel inside a screen (the Home's products and purchases panels) or a row of a list (a cart row) has no navigation of its own, so it has **no presenter**: it is a segment, a smaller scope in a field of the owner's scope, with a view of its own. The owner binds its actions and puts it in its scope. The Home loads the panels' data with a `Delivery` (see Rollback): started in `applyParameters`, run off the turn once the navigation is accepted, and answered in a later turn of its own:

```mermaid
sequenceDiagram
    participant Home as HomePresenter
    participant Seg as ProductsPanelScope (segment)
    participant View as HomeView
    participant Repo as app.actions (ActionRunner)

    Note over Home: constructor
    Home->>Seg: products = ProductsPanelScope()
    Home->>Seg: products.onOpenProduct.bind { … }
    Home->>Home: productsLoad = delivery { products.products = it }

    Note over Home: applyParameters() — in the navigation
    Home->>Home: productsLoad.start { actions.run(ProductListQuery()) } — waits for the commit
    Home->>Home: scope.productsPanel = products — SYNC

    Note over Home: navigation accepted (afterCommit): the call starts, off the turn
    Home->>Repo: actions.run(ProductListQuery()) — SUSPEND (I/O)
    Note over View: meanwhile the screen is painted and answers:<br/>products is null, the panel shows that they are loading
    Repo-->>Home: ProductListQuery.Outcome (List<ProductItem>) → List<ProductInfo>

    Note over Home: a turn of its own (runAction), guarded: still the last start, presenter still live
    Home->>Seg: products.products = result — SYNC

    Note over View: next paint
    View->>View: RenderSlot(scope.productsPanel) → ProductsPanelView (from the technology's catalog)
```

A segment needs nothing from the framework: the presenter creates it (`private val products = ProductsPanelScope()`), binds its events (`products.onOpenProduct.bind { … }`) and puts it in a field of its scope. A change in a segment repaints its own view, not the owner's whole screen. The cart uses the same mechanism for its rows: `CartScope.rows` is a list declared with `scopes()`, each row a `CartItemScope` with its own `onRemove` and `onModifyQuantity`. The presenter reuses a row, by identity, while its product stays in the cart, and drops the one that leaves from the list (`rows.keys.retainAll(alive)`), so changing a quantity repaints that row and the total, not the list. The row that left leaves the screen with the list: the technology notices it when it redraws the cart's view.

### When to Use and When NOT to Use Suspend

```mermaid
flowchart TD
    Q1{Does the function do I/O?\nnetwork, disk, database}
    Q2{Does the function navigate?\ncall XxxKeys.flip}
    Q4{Does the function only\nmutate the scope?}

    Q1 -->|Yes| SUSPEND["✅ suspend"]
    Q1 -->|No| Q2
    Q2 -->|Yes| SUSPEND
    Q2 -->|No| Q4
    Q4 -->|Yes| NOSUSPEND["❌ NOT suspend"]
    Q4 -->|No| NOSUSPEND

    style SUSPEND fill:#e3f2fd,stroke:#1565c0
    style NOSUSPEND fill:#e8f5e9,stroke:#2e7d32
```

**Examples in CartPresenter:**

```kotlin
// the bodies behind the row's actions (onModifyQuantity; onRemove, once the user said yes to askToRemove) and the cart's onBuy

// ❌ NOT suspend — only works on the local (in-memory) cart
private fun onModifyQuantity(productId: Long?, quantity: Int?) {
    // … validation …
    val kept = cart.modifyProductQuantity(productId, quantity)  // sync: what the item holds now, or null
    if (kept == null) {
        alertProductNotFound()
        return
    }
    syncRows()  // sync: updates the rows and the total; the scope asks for the repaint
    if (kept.limited) alertQuantityLimited()  // more than CartManager.MAX_QUANTITY was asked: kept at it
    else scope.error = null                   // taken as asked: an earlier message no longer applies
}

// ❌ NOT suspend — the row's action: asks, and the answer comes in a turn of its own
private fun askToRemove(productId: Long?) {
    val item = cart.getCartItems().firstOrNull { it.id == productId } ?: return  // already gone: nothing to ask
    app.dialogs.confirm(this, Message.cartRemoveQuestion(product = item.name.orEmpty())) { yes -> if (yes) onRemove(productId) }
}

// ✅ suspend — may navigate (HomeKeys.flip)
private suspend fun onRemove(productId: Long?) {
    val modified = cart.removeProduct(productId)  // sync
    if (modified) {
        syncRows()  // the row that left is dropped from the list, before a navigation that could fail
        if (cart.getSize() == 0) {
            HomeKeys(app).flip()  // ← suspend: navigates
        }
    }
}

// ✅ suspend — does I/O (the prices read again, cart.commit) and navigates (ReceiptKeys.flip)
private suspend fun onBuy() {
    // … reads the current prices (actions.run(ProductPricesQuery(ids))); a total other than the one shown is shown, not bought …
    val purchaseId = cart.commit(app)  // ← suspend: the server's checkout action records the purchase
    ReceiptKeys(app).apply { this.purchaseId = purchaseId; purchaseMade = true }.flip()  // ← suspend: navigates
}
```

The events that call them (and the codeless `action { … }`, `actionOf { … }`) are always `suspend`; the bodies follow the rule above.

### Practical Rules for the Developer

1. **Mark a function `suspend` if and only if** it calls another suspend function (the server's actions, `flip`, a scope action). Do not add `suspend` "just in case".

2. **Never call `runBlocking` inside a presenter.** The `presenterScope` already is the coroutine; using `runBlocking` inside it causes a deadlock.

3. **Views are never suspend.** Installing the updater, painting, a view's `update()`/`release()` and all UI construction are synchronous. Use `safeCall` (or `safeAction`) to call the scope's actions from UI events.

4. **`safeCall` is fire-and-forget.** There is no return value. If you need the result of an async operation to update the UI, mutate `scope` inside the block: the scope asks for the repaint.

5. **Listeners can be suspend.** `CartManager` takes `suspend () -> Unit` commit listeners; `CartManager.commit` calls them one after the other, suspending on each.

6. **`ScopeSlot.setScope()` is synchronous.** It assigns a scope to the parent's slot and never involves I/O.

7. **Navigation actions (`flip`) are always suspend.** Any method that may navigate must be marked `suspend`, because `CubeNavigation.execute()` is suspend.

8. **The typical flow inside a `safeCall`:**

```mermaid
flowchart LR
    A["safeCall { ... }"] --> B["suspend I/O\n(fetch, commit)"]
    B --> C["Mutates the scope\n(synchronous)"]
    C --> D["the field calls the scope's updater\n(synchronous)"]
    D --> E["flush()\n(commitComputedState, then dirty views)"]

    style A fill:#fff3e0,stroke:#e65100
    style B fill:#e3f2fd,stroke:#1565c0
    style C fill:#e8f5e9,stroke:#2e7d32
    style D fill:#e8f5e9,stroke:#2e7d32
    style E fill:#fce4ec,stroke:#880e4f
```

### Parallel Asynchronous Dispatch — Fire-and-Forget with a Result

There are cases where the presenter needs to fire an I/O operation **without blocking** the current action: for example, preloading data, sending telemetry, or fetching secondary information while the UI already shows the main content.

Because `presenterScope` is serial (`limitedParallelism(1)`), `app.presenterScope.launch { ... }` only **queues** the task: it starts when the code running there ends or suspends. If the goal is **truly parallel** execution, use a separate scope and, once the result is available, dispatch back to `presenterScope` to mutate the scope safely.

Presenters reach `presenterScope` through `app.presenterScope` (defined in `StoreApplication`).

#### Pattern: Parallel Scope with Return to presenterScope

```kotlin
// Inside a presenter (app is StoreApplication)
private suspend fun onEnter() {
    // Show immediately with partial data
    scope.loading = true

    // Fire the heavy operation in parallel — does NOT block
    CoroutineScope(Dispatchers.Default).launch {
        try {
            val extra = repository.fetchExtraInfo(id)  // parallel I/O

            // Return to presenterScope to mutate the scope
            app.presenterScope.launch {
                scope.extraInfo = extra
                scope.loading = false
            }
        } catch (e: Exception) {
            app.presenterScope.launch {
                scope.error = ScopeError(1, Message.errorUnexpectedWithCause(cause = e.message ?: e::class.simpleName.orEmpty()))
                scope.loading = false
            }
        }
    }
}
```

#### Sequence Diagram

```mermaid
sequenceDiagram
    participant UI as View (UI thread)
    participant PS as presenterScope (serial)
    participant BG as Parallel scope
    participant Repo as Repository (I/O)

    UI->>PS: safeCall → scope.onEnter()
    activate PS
    PS->>PS: scope.loading = true
    PS->>BG: launch → repo.fetchExtraInfo()
    Note over PS: Does not wait — continues
    deactivate PS
    Note over PS: Current action ends,<br/>UI already shows partial content

    activate BG
    BG->>Repo: fetchExtraInfo() — suspend
    Repo-->>BG: result
    BG->>PS: launch → scope.extra = result
    deactivate BG

    activate PS
    Note over PS: Runs on presenterScope (safe)
    PS->>PS: scope.extraInfo = result
    PS->>PS: scope.loading = false
    deactivate PS
```

#### Contrast with Serial (Queued) Mode

If the operation does not need to be parallel, only decoupled from the current action, just queue it on `presenterScope` itself:

```kotlin
// Queued — starts when the current action ends or suspends (serial, no parallelism)
app.presenterScope.launch {
    val data = repository.sendAnalytics(payload)
    // Can mutate the scope directly here (already on presenterScope)
    scope.analyticsConfirmed = true // the scope asks for the repaint
}
```

A coroutine launched this way is not an action of the application: it does not wait for the action in progress, and what it does between its own suspensions may fall in the middle of one that is waiting on I/O. When it must not — it navigates, or it reads state an action changes in steps — run its body with `app.runAction { … }`, or start it with `app.launchNavigation { … }`, which does that and shows a failure as the unexpected-error alert. A failure nobody catches in a bare launch reaches the scope's handler, which shows the same alert.

```mermaid
flowchart TD
    Q{Must it run in<br/>parallel with the<br/>current action?}
    Q -->|Yes| PAR["Separate scope<br/>+ dispatch via<br/>app.presenterScope.launch"]
    Q -->|No| SER["app.presenterScope.launch<br/>(queued, serial)"]

    PAR --> R1["⚠️ Do NOT mutate the scope<br/>outside presenterScope"]
    SER --> R2["✅ Can mutate the scope<br/>directly"]

    style PAR fill:#e3f2fd,stroke:#1565c0
    style SER fill:#e8f5e9,stroke:#2e7d32
    style R1 fill:#fff3e0,stroke:#e65100
    style R2 fill:#e8f5e9,stroke:#2e7d32
```

#### Safety Rule

> **Every `scope` mutation (and so every repaint request) must happen inside `presenterScope`.**
>
> If code is running on a parallel scope, it must dispatch back via `app.presenterScope.launch { ... }` before touching the presenter's scope. Breaking this rule causes silent race conditions.
