# 0153. A field's writer keeps the view's state of the field

- **Date:** 2026-12-30
- **Status:** Accepted; amends [0152](0152-a-form-field-is-one-declaration-of-the-scope.md); amended by [0156](0156-a-day-a-moment-and-a-time-travel-as-iso-text-typed-in-every-client.md)

## Context

A remote view writes a form field ([0152](0152-a-form-field-is-one-declaration-of-the-scope.md)) into its form data. If that were all it did, the client's copy of the scope would stay at the last value the host sent, so while the user typed, `scope.street` in the view would not be what the field showed.

Two things would follow. Every view would keep a text of its own for the field, set on each keystroke and reset from the scope. And a value the presenter wrote back that equalled the view's stale copy would not reach it: the host compares it with what was typed and sends it, but the client merges it into a copy that holds it already, sees no change, and draws nothing. A postal code cut to 8 digits would be cut the first time and not after; a draft cleared to `""` after a save would stay in the editor.

## Decision

**A field's writer keeps the view's state of the field with the value it sends:** the client's copy of the scope holds what the user typed. Once the value reaches the host (a live field after its round trip, a kept field with the next request), both hold it, and a value the presenter writes back that differs from it is a change the view draws.

- **A field has one name: its own.** Its form data name is the name of the scope's property that holds it, and the view's state holds it under the same name ([0152](0152-a-form-field-is-one-declaration-of-the-scope.md) refuses another when the scope is made).
- **The writers.** `GenerateViewContract` writes one per field, named after it, after the events: TypeScript `send.street(value)`, over `bridge.setField(vsid, "street", value)` in the React and Solid bridges (`ScopeCoordinator.setField`, `ViewBinding.setField`); Kotlin/JS `send.street(value)`, over `RemoteBridge.setField`. A live field's writer also submits its code silently; a kept one submits nothing. A nullable field's writer takes `null`, which takes the field out of the view's state. While the page is not connected neither the form data nor the state keeps the value, as no form data is kept ([0148](0148-a-page-takes-no-event-while-its-connection-is-down.md)).
- **The view is drawn again on its own keystroke**: `ViewBinding.setField` repaints the TypeScript bridges' view (React needs it for a controlled `value={scope.street}`), and the Kotlin/JS bridge tells the view's `onChange`, as for a scope that came.
- **A view binds the field directly:** `value={scope.street}` and `onInput={(e) => send.street(e.currentTarget.value)}`, with no state of its own.
- **A field holds a text, a number, a boolean or an enum.** For those the value the writer sends is the value the state carries: a string, a number (a Kotlin/JS `Long` as a JavaScript number), the enum's constant name. The scope refuses, when it is made, a field of the files the user chose or of a list's order; the generator refuses a field of any other type, naming it (a value with a conversion of its own, `FormParam.of`); a list or a structure stays an event's value. The generator also refuses a field named like a member of an emitter or a name its writers use (`state`, `view`, `constructor`, `vsid`, `bridge`).

## Consequences

- A value the presenter writes back reaches the view when it differs from what the host holds. Two limits: the host holds a kept field's typed value only once the next request brings it, so a value the presenter sets meanwhile equal to what the host holds is no change, and the view keeps showing what was typed; and a whole scope sent again (`Scope.changed()`, a reconnection) replaces text typed but not sent yet.
- A view that shows a field draws again on each keystroke.
- While the page is not connected, `setField` keeps nothing, the view's state included ([0148](0148-a-page-takes-no-event-while-its-connection-is-down.md)): an input bound to the state (`value={scope.street}`) goes back to the held value at each keystroke until a handshake is answered, so the user sees that nothing is taken.
- No wire changes for the client: what it sends is form data and silent events, as before; the rule is the clients' own, shown by each bridge's tests (`fieldState.test.ts`, `FieldStateTest`).

## Alternatives considered

- **Every type, converted to the state's shape** by each writer (a term of an order to its object, a structure to its JSON). More generated code in two languages, for fields nobody types.
- **The host sends a value written back whatever the view holds**, with a mark that it must be applied. The view's state would still not be what the user typed, and every view would still keep its own text.
