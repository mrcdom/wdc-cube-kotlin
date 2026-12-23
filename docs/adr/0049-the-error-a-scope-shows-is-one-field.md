# 0049. The error a scope shows is one field: its code and its message together

- **Date:** 2026-12-20
- **Status:** Accepted; ports decision 0047 of the Java framework to Kotlin. Amends [0021](0021-ui-texts-in-one-catalog.md) (the message a presenter gives now travels inside the error); the delegate is now `prop`/`keptProp` ([0085](0085-one-name-for-each-public-concept-in-both-frameworks.md))

## Context

A WDC Store screen that tells the user what went wrong kept it in two fields of its scope: `errorCode` (an `Int`, 0 for none) and `errorMessage` (a `Message?`). The login, the home, the product and the cart each declared the pair. Every presenter set both, one after the other, and cleared both. Every view read the message, and the tests read the code. The types could not show a change of one without the other: a code with no message, or a message under the code of the error before. Any application built on the cube needs the same pair.

## Decision

**The error is one value, in one field.** `framework-cube` has `ScopeError<M : Any>`, a data class of the `code` and the `message`. The message is of the application's own type: the Store's `Message`, a catalog key and its arguments; an application whose messages are plain texts uses `ScopeError<String>`. The message needs value equality (a data class, a string, or an `equals` of its own), because that is how the field tells a change. A scope declares the field like any other:

```kotlin
var error: ScopeError<Message>? by field(null)              // in the scope

scope.error = ScopeError(3, Message.errorEmptyCartPurchase()) // in the presenter
scope.error = null
```

- **No error is `null`.** There is no code 0: `ScopeError` refuses it.
- **It is a field like any other.** Assigning an equal error is no change, and an error with another code is a change. A failed navigation gives the field back. A view that consumes it while painting may clear it with `Scope.setSilently`; no Store view does, since each shows the error until the presenter clears it.
- **It goes to a remote view as itself:** `"error": {"code": 1, "message": {"key": …, "args": {…}}}`, because `ScopeError` is a `ScopeValue` and writes its message the way a scope writes any value (a `ScopeValue` by itself, a string as a string). With no error, the field is left out, as every `null` field is. The React Kotlin views read it with `RemoteScope.errorText()`, and the TypeScript views with the `ScopeError` type of `i18n.ts`.

**Unlike the Java framework**, there is no `ErrorProp` and no `errorProp()`. The Java framework needs a `Prop` subclass for `set(code, message)`, `clear()`, `code()` and `message()`. In Kotlin, a nullable field and a data class already give those: `scope.error = ScopeError(…)`, `scope.error = null`, `scope.error?.code`, `scope.error?.message`. Being a data class, it also brings `copy` and the component functions into the public API, so adding a field to it later is a breaking change.

**The root's unexpected-error toast is a notice of another kind** and keeps its fields, `RootScope.errorMessage` and the counter `errorSeq` ([0041](0041-an-unexpected-error-is-a-counted-toast.md)).

## Consequences

- A presenter cannot set a code without its message, nor clear one and leave the other.
- The views read one field. On the wire, the two fields become one, and `"errorCode": 0` is no longer sent when there is no error.
- Any application gets the pattern from the framework instead of writing the pair again.
- The starter keeps its own pair until it moves to 0.6.0, since it builds against the published framework.
