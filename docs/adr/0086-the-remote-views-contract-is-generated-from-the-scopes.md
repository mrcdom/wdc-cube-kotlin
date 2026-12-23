# 0086. The remote views' contract is generated from the scopes

- **Date:** 2026-12-23
- **Status:** Accepted. Note (2026-12-23): Java now declares the silent event too (`Event.silent()`), and its generated sender calls `submitSilent`; amends [0062](0062-a-value-set-again-equal-is-no-change-and-a-field-is-drawn-again-alone.md), [0073](0073-events-are-declared-by-the-scope.md)

## Context

A remote view learns two things about each scope it draws: what the scope sends (its fields, with their names and types) and how to fire each of its events (the event code, and the names of the form fields the event reads). Until now, each of the Store's two React clients wrote both by hand:

- The TypeScript view declared a type per scope (`type CartScope = { total?: number … }`) and constants for the codes (`const ON_BUY = 1`). It called `bridge.setFormField(vsid, 'p.quantity', …)` with the form name spelled out.
- The Kotlin/JS view read each field by name (`scope.int("quantity")`) and sent the same codes and names.

None of this was checked. A code, a field name or a type changed in a scope broke a view without a compile error. The change showed only when someone clicked.

The Java framework generates this contract from the scopes (its ADRs 0043, 0045 and 0051). Its `GenerateViewContract` writes, for each client, the scope's state typed and one sender per event, and a test fails while the committed files are stale. The user decided to bring it to Kotlin, for both React clients, with the documentation read from the KDoc of the sources, as Java reads the javadoc.

Kotlin differs from Java in two ways that matter here.

- **A scope's field is private to the framework.** Java's `Prop` is a public field that the generator reads. Kotlin's `prop(…)` is a delegate around a private class.
- **The structures write their own JSON.** A Java structure is serialized by reflection, so the shape on the wire and the shape in the contract are the same by construction. Kotlin's common code has no reflection outside the JVM. So each structure (`ScopeValue`) writes itself by hand in `writeJson`, and a hand-written writer can leave a field out: `ReceiptForm` did not send `purchaseId`, and `ReceiptItem` did not send `id`.

## Decision

**`:store-scripts` generates the remote views' contract from the presentation's scopes, for both React clients, and the files are committed.** `./gradlew :store-scripts:generateViewContract` writes them, and `ViewContractTest` (in `:store-tests`) fails while a file is stale, missing or left over.

For each scope with a `CLASS_ID` (the presentation's, and the framework's dialogs), it writes:

- **The state:** each field the scope sends (`sent = false` is left out), under its name on the wire, with its type and its KDoc. A scope it holds goes as `"<field>ViewId"`, a list declared with `scopes()` as `"<field>ViewIds"`. In TypeScript every field is optional, as in Java's TypeScript output: a scope leaves out a null and a blank string, and the bridge holds no state before the first write. The Kotlin/JS state reads a boolean as `false` and a list as empty when absent, as the bridge's `RemoteScope` always did, except a list the scope declares nullable (the products panel's `products`, absent until loaded), which reads as `null`.
- **The emitter:** its `CLASS_ID`, and one sender per event, named after its property and typed by the event's type arguments (`EventOf<Int>` gives `(quantity: number)`). The sender sets the form fields the event reads, ciphered where the scope says so (`setSecretFormField`), and submits the code. A view never names a code or a form field again.
- **A silent event:** an event the scope declares with `silent = true` (`eventOf(3, FormParam.asInt("p.capacity"), silent = true)`) is sent by `submitSilent`, so the request does not count as the user's: the page does not go busy and holds no click. The purchases panel's capacity is the one: the panel sends it when it measures itself, with no click. `ScopeEvent` gains `silent`, and the declarers gain the parameter. Before, both views called `submitSilent` by hand; the Java view sends this event with a plain `submit`, and the same declaration goes to Java in the next report.
- **Each structure** the fields carry (a `ScopeValue`), as a type of its own, with its KDoc. A non-null number or boolean of a structure is required; anything else is optional. **A structure leaves a null field out**, as Java's does: a structure arrives whole and replaces the one before, so inside it a null and an absent field read the same, and only at a scope's top level does a `null` say something (a patch's removal). `ProductInfo` and `ReceiptItem` used to write `null`; `ViewContractTest` now checks that no structure writes one.

The output follows the Java contract:

| Client | Where | What a scope gives |
|---|---|---|
| TypeScript | `remote.react.typescript/src/scripts/generated/contract/<path>/<File>.ts` | `type CartState`, `class CartEmitter` (`new CartEmitter(view).onBuy()`) |
| Kotlin/JS | `remote.react.kotlin/…/contract/<path>/<File>.kt`, package `br.com.wdc.store.view.remote.react.kotlin.contract.<path>` | `class CartState(scope: RemoteScope)` with typed getters, `class CartEmitter(bridge, vsid)`, and the hook `useCartScope(props)`, which gives both (`val (state, send) = useCartScope(props)`) |

`<path>` is the class's package after the application's (`presenter/restricted/cart`), or its whole package if it is outside it (`br/com/wdc/framework/cube`). There is one file per source file of scopes, so `CartScope.kt` gives `CartScope.ts` with both `CartState` and `CartItemState`, and one file per structure.

To describe a scope, the generator uses two JVM tools of `framework-cube`:

- **`DeclaredEvents.of(scopeClass)`**, as in Java: for each event, the property that holds it, its code, the names of its values, which of them are ciphered and whether it is silent.
- **`DeclaredProps.of(scopeClass)`**, Kotlin's own: the fields the scope declares, in order, each with whether it is sent and whether it holds a list of scopes. It takes the place of reading Java's public `Prop` fields.

Both make the scope with no arguments. The framework's dialogs take their values in the constructor, so `DeclaredEvents` makes them itself with placeholders. The types come from `kotlin-reflect`. Every type parameter of the framework's scopes (`ConfirmScope<M>`, `ScopeError<M>`) is the Store's `Message`.

**A structure's shape is the properties of its class:** the primary constructor's for a data class, the public ones otherwise. `ViewContractTest` makes each structure with every value given, runs its `writeJson`, and checks two things: that it writes exactly those fields, and that each has the contract's type. `ReceiptForm` now sends `purchaseId`, and `ReceiptItem` sends `id`.

**A Kotlin view takes its scope with one call.** A Kotlin/JS view is a function component, so each scope's file also has a hook, `useXScope(props)`, which takes the bridge from the context of the views, ties the view to its scope (it repaints when the host sends it) and returns the state and the emitter as a pair. A view writes `val (state, send) = useCartScope(props)` and never builds a state or an emitter itself; a part of a view that fires its events (the Home's header) takes the emitter as a prop, since a second call for the same view would take its repaint over. The TypeScript views are classes and keep the Java form: the state is `this.scope`, typed by the class's parameter, and the emitter one field, `readonly send = new CartEmitter(this)`. The difference comes from the platform's kind of component.

The generator also refuses two scopes that share a `CLASS_ID`, as Java's does, or one that takes the browser's, which Java's test checks (here `ScopeClassIdTest` checks it too). It reads `CLASS_ID` as the host does, a public static field.

**The browser's scope has no contract.** `BrowserScope` is the remote layer's, not the Store's, and the contract holds the Store's scopes, as in Java (its ADR 0043). Both browser views keep their one event code and field names by hand.

## Consequences

- A change to a scope's events or fields that a view does not follow is a compile error in that view, after the contract is regenerated. The test makes sure the contract is regenerated.
- The views lose their hand-written scope types, event codes and form names. A form value that no event reads can no longer be sent: the product view's `quantity`, which nothing on the server read, is gone.
- The Kotlin/JS state reads an id as a `Long`, which in JS is an object; the generated Kotlin emitter sends it as a number (`.toDouble()`), so a view cannot send one as an object. They draw from `XState` and fire through `XEmitter`, and they register under `XEmitter.CLASS_ID`.
- The KDoc of the scopes and of their structures is now also documentation for the clients. A scope field without KDoc gets none in the contract.
- A structure's `writeJson` stays hand-written, but for a structure a scope carries it can no longer differ from the class. A field that should not go to the client has to leave the structure. A `ScopeValue` no scope carries (`CartItem`, which goes only to the checkout) is not checked.
- `ViewContractTest` declares the generated files and the sources it takes the KDoc from as inputs of the test task, so a hand edit of a generated file, or a change only to a KDoc, runs it again.
- `:store-scripts` now depends on `:store-presentation`, `framework-cube-remote-backend` (for the browser's `CLASS_ID`) and `kotlin-reflect`. `:store-tests` uses `kotlin-reflect` to make the samples.
- Java generates for its other clients too (Flutter, TeaVM, SWT, Codename One, the probe). Kotlin has only the two React clients, so only those get a contract.
