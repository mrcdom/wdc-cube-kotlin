# 0085. One name for each public concept

- **Date:** 2026-12-23
- **Status:** Accepted; the place's name is `name`, by [ADR 0090](0090-a-places-name-is-name.md); amends [0002](0002-the-cube-knows-only-scopes.md), [0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md), [0049](0049-the-error-a-scope-shows-is-one-field.md), [0073](0073-events-are-declared-by-the-scope.md), [0079](0079-every-failure-of-the-api-has-a-code-and-the-document-says-which.md), [0081](0081-the-stores-screens-and-schema-take-clearer-names.md)

## Context

A review of the framework's public API found names that said less than they could, or that read as something else. For example, a scope field was declared with `field`, which in Kotlin is the backing field inside an accessor; an action's implementation was registered with `ApiRegistry.on`, which does not say what the call does; and a form's values were `ScopeEvent.params`, a name that does not say they are the form's.

0.6.0 is not published yet, so renaming now costs nothing for anyone who uses a released version.

## Decision

**Each public concept has one name, the one that says better what the thing does.** A codec keeps its form: it is the class's companion, `companion object Codec`, and a call passes the class's name alone (`answer(ProductInfo)`), `ApiErrorBody`'s included. The wire protocol does not change.

This record lists what changes.

| Module | Was | Is | Why |
|---|---|---|---|
| `framework-cube` | `Scope.field(…)`, `Scope.keptField(…)` | `prop(…)`, `keptProp(…)` | In Kotlin, `field` is the backing field inside an accessor: `var x by field(0)` reads as something else. |
| `framework-cube` | `ScopeEvent.params` | `formParams` | It is the list of the form's parameters. |
| `framework-cube` | `FormParam.long`, `int`, `string` | `asLong`, `asInt`, `asString` | `as` says what the call reads the value as. |
| `framework-cube` | `CubeApplication.setAttribute`, `getAttribute`, `removeAttribute` | removed | Nothing used them. An intent's attributes stay. |
| `framework-cube-remote-backend` | `RemoteApplicationRegistry.onCreated`, `onMessage` return `AutoCloseable` | return `Registration` | Both commons modules already have `Registration` for a listener that can be removed. |
| `framework-cube-remote-backend` | `RemoteAppSecurity.sign`, `verify` | `signAddress`, `verifyAddress` | It signs only addresses. |
| `framework-cube-remote-backend` | `RemoteBrowserPresenter.VSID` | `BROWSER_VSID` | It is already the TypeScript bridge's name. The value does not change. |
| `framework-cube-remote-bridge` | the internal close codes `SESSION_INVALID`, `UNSUPPORTED_PROTOCOL`, `SESSION_REPLACED` | `CLOSE_SESSION_INVALID`, `CLOSE_UNSUPPORTED_PROTOCOL`, `CLOSE_SESSION_REPLACED` | The same names as in the TypeScript bridges. |
| `framework-cube-remote-bridge`, `wdc-cube-remote-bridge`, `wdc-cube-remote-bridge-react` (npm) | `setFormField(vsid, name, value, secret = true)` | `setSecretFormField(vsid, name, value)`; `setFormField(vsid, name, value)` for the rest | A `true` at the end of a call says nothing to the reader. |
| `framework-api` | `ActionAnswer.void`, `ActionAnswer.bytes` | `isNone`, `isBytes` | A check reads as one. |
| `framework-api` | `noAnswer()` | `ActionAnswer.none()` | The factory sits on the type it makes. |
| `framework-api` | `HttpMethod.writes` | `isWrite` | A check reads as one. |
| `framework-api-server` | `ApiRegistry.on(contract) { … }` | `register(contract) { … }` (by a factory since [ADR 0163](0163-every-implementation-is-an-object-made-for-each-call.md)) | It says what the call does. |
| `framework-rest` | the OpenAPI security scheme `bearerAuth` | `bearer` | The name of the scheme it describes. This changes the served OpenAPI document: a client generated from it sees the new name. |

## Consequences

- An application written for 0.5.0 must rename these calls when it moves to 0.6.0. The 0.6.0 release notes list them.
- A client generated from the old OpenAPI document finds the security scheme under a new name.
- The label `return@on` in `ProductApiImpls` becomes `return@register`, as in any `register { }` block.
- The starter keeps the released version's names until it moves to 0.6.0.
