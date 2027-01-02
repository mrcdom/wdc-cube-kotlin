# 0152. A form field is one declaration of the scope

- **Date:** 2026-12-30
- **Status:** Accepted; amended by [0153](0153-a-fields-writer-keeps-the-views-state-of-the-field.md): a field's writer keeps the view's state of the field, which holds a text, a number, a boolean or an enum; and by [0156](0156-a-day-a-moment-and-a-time-travel-as-iso-text-typed-in-every-client.md): a day, a moment or a time too

## Context

What the user types reached a scope in one of two ways, and neither was enough.

- **A sync the presenter set**, `scope.onSync { formData -> … }`, which the remote host ran before the events of a message. Nothing declared which names it read: the generated contract had no way to write them, so no view could send one through it, and the hook had no use left outside the tests. It also read a value only when the client sent it with an event: a presenter could not follow the typing (a Save to enable, a total to compute).
- **A silent event per field**, `eventOf(2, FormParam.asString("p.street"), silent = true)` next to a `prop` for the value, bound to a method that writes the value back. Two declarations per field and a method each, and a message per keystroke, even for a field read only when the form is saved.

What a form's field needs: most react at once (a postal code looks the address up, a choice reloads the next list); others normalize what was typed, at once too; some matter only when the form is used.

## Decision

**A form field is one declaration of the scope: a property that holds the value, with its form data name and conversion (a `FormParam`), and when a change reaches the host.**

```kotlin
var street: String? by field(FormParam.asString("street"), "")                // with the page's next event
var postalCode: String? by liveField(5, FormParam.asString("postalCode"), "")  // at once
```

- **It is a field of the scope like any other**, read and set as a `prop` is, and sent to the view as one. Kotlin's property delegate gives it its name, so the form data name is checked when the scope is made: it must be the property's own (`p.` names an event's values, so a field and a value never meet), and an event of the same scope may not read a value of that name.
- **`field(param, initial)` goes with the page's next event**, of any of its views: the view keeps the value in its form data and nothing goes on its own; the host takes it before it runs the events of that message (`Scope.sync`). The browser's keep-alive is a request too: a value kept when it goes rides on it, and is taken then. For what matters only when the form is used.
- **`liveField(code, param, initial)` goes at once**, as an event its view fires without the user, with that code and the value. On the wire it is a silent event ([0148](0148-a-page-takes-no-event-while-its-connection-is-down.md) applies to it as to any): the page does not show itself busy, and the code is unique in the scope, as every event's. The code is explicit, as every event's is.
- **The presenter binds a reaction only where it has one**, once, in its constructor: `scope.onInput(scope::postalCode) { onPostalCode(it) }`. It runs guarded, as an event's body (its failure to `onActionFailure`, the address published after), and only when the value changed. A field without one only holds the value, for the presenter to read when it needs it. A presenter released lets go of the reactions it bound on its own scope, as of its events; a live field's event stays bound to the field.
- **What the user typed is held without a repaint** (the view shows it already), outside any navigation's journal. What the presenter sets afterwards (a value normalized as it was typed) goes out as any change, and a value equal to what was typed does not.
- **A local view writes with `scope.input(scope::street, value)`**, a `suspend` call that runs in the turn of the application's actions; a remote one through the writer its generated emitter has for the field ([0153](0153-a-fields-writer-keeps-the-views-state-of-the-field.md)).
- **A ciphered value is no field.** The field's value is part of its scope, which goes to the client whole the first time and after a reconnection; a secret (a password) goes as the value of the event that uses it. `field(FormParam.ciphered(…), …)` fails when the scope is made, and so does a field of the files the user chose (`FormParam.files`, `file`) or of a list's order (`asSort`): a field holds a text, a number, a boolean or an enum ([0153](0153-a-fields-writer-keeps-the-views-state-of-the-field.md)). A value of another type with a conversion of its own (`FormParam.of`) is refused by the generator.
- **A view's form data is taken whole or not at all.** `Scope.sync` (now `suspend`) checks every name first: one that is neither a field of the scope's form nor a value one of its events reads is the client's mistake (`ClientInputException`), as is a value that does not convert; then none of that view's form data is taken, none of that view's events in the same message runs (a Save would read the values from before, and the event's own values came in the same refused form data), and the host sends the view again as it has it ([0026](0026-what-a-remote-client-gets-wrong-is-discarded.md)). The rule is per view: the other views of the message, taken before or after, go on. Hostile input is never a failure of the host.
- **What was orphaned goes.** `Scope.onSync` goes. `Scope.sync(formData)` stays, as the taking of the kept fields, and `RemoteViewImpl.syncClientToServer` (now `suspend`) calls it as before. `DeclaredFields` gives the generator a scope's fields; a live field's event is not among `DeclaredEvents`.
- **The WDC Store declares no field.** Its scopes read their values as events' arguments (the login's name and password, a quantity), and the Home's capacity is what a view measures, not what a user types: it stays a silent event. The host conformance fixture `host/17-form-fields.json` shows the rule, and both host runners (in process and over the WebSocket) run it.

## Consequences

- A field is one line in the scope and, where the presenter reacts, one `onInput`; a field read only on save sends no message per keystroke.
- The view never names a form data field: it calls the writer, as it sends an event.
- A silent event (`silent = true`) stays, for what a view measures.
- A client that sends form data under names its scope does not declare has it discarded. Before, a sync the presenter had not set ignored it.
- A normalized value written back while the user goes on typing can arrive after a newer keystroke and replace it; a field that normalizes is a live one, so the window is one round trip, as with a silent event.

## Alternatives considered

- **A field as an object** (`val street = field(…)`, read as `scope.street.value`), as the events are. Its name would not be known to the scope without reflection, which common code does not have, and every read of the value would differ from a `prop`'s.
- **A live field without a code**, whose writer sends a message with only form data. One number less per field, but a new kind of message for the clients and the host, with its order next to the events to define; the silent event already is that message.
- **Every field live**, with no sync. Simpler, but a field read only on save would cost a message per keystroke.
- **Unknown names ignored**, as the old sync did. Lenient, but a misspelled field would go unnoticed, and nothing declares what a view may write.
- **A reaction on every write**, the same value included: typing a letter and erasing it would run it twice for nothing.
