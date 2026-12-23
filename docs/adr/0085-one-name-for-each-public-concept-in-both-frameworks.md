# 0085. One name for each public concept in both frameworks

- **Date:** 2026-12-23
- **Status:** Accepted; the place's name is `name`, by [ADR 0090](0090-a-places-name-is-name.md); amends [0002](0002-the-cube-knows-only-scopes.md), [0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md), [0049](0049-the-error-a-scope-shows-is-one-field.md), [0073](0073-events-are-declared-by-the-scope.md), [0079](0079-every-failure-of-the-api-has-a-code-and-the-document-reads-as-the-java-one.md), [0081](0081-the-stores-screens-and-schema-read-as-the-java-ones.md)

## Context

The Kotlin and Java frameworks are meant to be the same architecture. They should differ only where the platform forces a difference. A comparison of their public APIs found 37 concepts that had a different name on each side. For example, Kotlin went to a place with `flip` and Java with `navigate`; Kotlin declared a scope field with `field` and Java with `prop`; Kotlin registered an action's implementation with `ApiRegistry.on` and Java with `register`.

A different name for the same thing makes each side harder to read for anyone who knows the other. It also hides real differences: a reader has to check whether `params` in Kotlin and `params()` in Java are the same thing, and they are not. 0.6.0 is not published yet, so renaming now costs nothing for anyone who uses a released version.

## Decision

**Each public concept has one name, the same in both frameworks.** For each of the 37 concepts, we kept the name that says better what the thing does, whichever side it came from. The two names differ only where the language forces it: for example, a Kotlin property `isWrite` is a Java getter `isWrite()`. A codec is one of these cases. In Java it is a constant, `CODEC`. In Kotlin it is the class's companion, `companion object Codec`, and a call passes the class's name alone (`answer(ProductInfo)`). So the Kotlin codecs keep that form, `ApiErrorBody`'s included. The wire protocol does not change.

This record lists what changes on the Kotlin side. The Java side renames the rest, through the report to the Java framework.

| Module | Was | Is | Why |
|---|---|---|---|
| `framework-cube` | `Scope.field(…)`, `Scope.keptField(…)` | `prop(…)`, `keptProp(…)` | In Kotlin, `field` is the backing field inside an accessor: `var x by field(0)` reads as something else. |
| `framework-cube` | `ScopeEvent.params` | `formParams` | In Java, `params()` is the list of names; the list of form parameters is `formParams()`. |
| `framework-cube` | `FormParam.long`, `int`, `string` | `asLong`, `asInt`, `asString` | Java cannot have a method named `int`; Java's `asInteger` becomes `asInt`. |
| `framework-cube` | `CubeApplication.setAttribute`, `getAttribute`, `removeAttribute` | removed | Nothing used them. Java's `attributeMap` goes too: it is a protected field that nothing reads, made by `createAttributeMap()`, which the Java Store overrides. An intent's attributes stay. |
| `framework-cube-remote-backend` | `RemoteApplicationRegistry.onCreated`, `onMessage` return `AutoCloseable` | return `Registration` | Both commons modules already have `Registration` for a listener that can be removed. |
| `framework-cube-remote-backend` | `RemoteAppSecurity.sign`, `verify` | `signAddress`, `verifyAddress` | It signs only addresses. |
| `framework-cube-remote-backend` | `RemoteBrowserPresenter.VSID` | `BROWSER_VSID` | It is already the name in both TypeScript bridges. The value does not change. |
| `framework-cube-remote-bridge` | the internal close codes `SESSION_INVALID`, `UNSUPPORTED_PROTOCOL`, `SESSION_REPLACED` | `CLOSE_SESSION_INVALID`, `CLOSE_UNSUPPORTED_PROTOCOL`, `CLOSE_SESSION_REPLACED` | The same names as in the TypeScript bridges. |
| `framework-cube-remote-bridge`, `wdc-cube-remote-bridge`, `wdc-cube-remote-bridge-react` (npm) | `setFormField(vsid, name, value, secret = true)` | `setSecretFormField(vsid, name, value)`; `setFormField(vsid, name, value)` for the rest | A `true` at the end of a call says nothing to the reader. |
| `framework-api` | `ActionAnswer.void`, `ActionAnswer.bytes` | `isNone`, `isBytes` | Java's checks are `isNone()` and `isBytes()`. |
| `framework-api` | `noAnswer()` | `ActionAnswer.none()` | It is Java's factory. |
| `framework-api` | `HttpMethod.writes` | `isWrite` | Java has `isWrite()`. |
| `framework-api-server` | `ApiRegistry.on(contract) { … }` | `register(contract) { … }` | It is Java's name, and it says what the call does. |
| `framework-rest` | the OpenAPI security scheme `bearerAuth` | `bearer` | Java's name. This changes the served OpenAPI document: a client generated from it sees the new name. |

## Consequences

- An application written for 0.5.0 must rename these calls when it moves to 0.6.0. The 0.6.0 release notes list them.
- A client generated from the old OpenAPI document finds the security scheme under a new name.
- The label `return@on` in `ProductApiImpls` becomes `return@register`, as in any `register { }` block.
- The names that Java changes (`flip`, `placeOf`, `runAction`, `maxSessions` and the others) are in the report to the Java framework. Until Java applies them, the two sides still differ there.
- The starter keeps the released version's names until it moves to 0.6.0.
