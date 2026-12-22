# 0061. A scope goes as a patch of what changed

- **Date:** 2026-12-22
- **Status:** Accepted; amended by [0062](0062-a-value-set-again-equal-is-no-change-and-a-field-is-drawn-again-alone.md); amends [0016](0016-versioned-remote-protocol.md): the remote protocol is version 2. Follows the Java framework's ADR 0040 ("A scope goes as a patch of what changed")

## Context

On the remote channel, every change to a scope sent the whole scope again. Setting one field marked the view dirty, the host wrote every sent field, and the client replaced what it had. Splitting a screen into segments and rows, each a scope with its own view, limits the cost, but only where the application splits. A screen kept in one scope sent the whole screen for each field that changed.

The host already knows what changed. Every observed field is a `Scope.Field`, and every change goes through its setter; only the message to the view said "this scope changed", not "this field".

## Decision

**A scope goes whole the first time its view writes it, and after that as a patch of the fields changed since the view's previous write.**

- **A clock of changes.** `Scope` keeps a counter shared by every scope (`Scope.stamp()`). A field's setter, and a value a failed navigation gives back (`restore`), stamp the field with the next tick once the value is in place. `setSilently` does not stamp: what wrote it, the client typing, already has the value. `Scope.changed()`, a change no field sees, stamps the whole scope.
- **A field changes while the host writes.** In Kotlin the actions run on the presenters' thread and the host writes on its own, so a field may change during a write. The setter marks the field as being stamped (a tick later than any) before it puts the value, and takes its tick after: a write that reads the field meanwhile includes it whatever value it finds, and a write that read the old value comes before the tick, which then sends it again. `changed()` marks the scope the same way. A value may go twice; none is missed, as long as one thread at a time changes a field (the application's actions run one at a time). Two threads setting the same field at once (outside the actions) may leave the last value with the older tick, and that value may not go: the KDoc of `Scope` says so.
- **The view remembers where the client is.** `RemoteViewImpl` takes `Scope.stamp()` before it writes, and writes the fields stamped after its previous write (`Scope.write(instanceId, json, since, viewIdOf)`, which says what it wrote, `Scope.Written`, or writes nothing when nothing changed).
- **On the wire, `"~": true`** after `"id"` marks a patch. The client merges it field by field: a field present replaces the one before, `null` removes it, an absent field stays. A field the whole scope would omit (null, blank) goes as `null` in a patch, under the name it would use: `<name>ViewId` for a field that held a scope. A list of scopes goes whole, under `<name>ViewIds`, when it changes. A field that ever held a scope may change kind (a field typed `Any?`): the patch also writes `null` under the one of its two names, `<name>` and `<name>ViewId`, that the whole scope would not have, so the client keeps nothing of what the field held before.
- **The whole scope goes again** on the first write of a view, on `changed()`, and when the client may have lost or misread what it had (`RemoteViewImpl.resend()`): the answer to a handshake on a started session, an answer that could not be built or sent, the browser's start event (`updateAllViews`), an event to a view the client should no longer have, and what the client sent that the view did not take, or an event whose action failed (`redraw()`, the view drawn again as the host has it).
- **A dirty view with nothing to patch writes nothing.** The message is decided before the views are written, so a message whose dirty views all had nothing to say still goes, with `"scopes": []`: a field not sent (`sent = false`) marks the view dirty and writes nothing, and so does a view marked dirty again by a change an earlier write already took. Clients take an empty list as no change.
- **Children are tracked by field.** A view releases the views it no longer refers to when it is written. A patch rewrites only some fields, so each view keeps the views it refers to per field, and replaces only the entries of the fields written, and of the fields it referred to a view by (an override of `write` may not name them all). A whole write replaces them all.
- **Protocol version 2.** A version 1 client would apply a patch as a whole scope and lose the fields the patch did not carry. The host speaks only version 2 and refuses version 1 with `unsupported-protocol`.
- **`Scope.write(instanceId, json, viewIdOf)`**, which writes the whole scope (`toJson` uses it), is no longer `open`; the open one is the four-argument `write`. An override that always writes the whole scope, with no `"~"`, stays right as long as it says so (`Written.whole`): the client replaces what it had.

## Consequences

- What travels after a change is proportional to what changed, field by field.
- The granularity is the field. A field holding a list of structs still goes whole when the list changes; for large lists, rows as segments (`scopes()`) remain the answer.
- Every remote client merges patches: both bridges (TypeScript and Kotlin) and the load test's virtual client. The local technologies (Compose, the native views) are not affected: they redraw from the scope they hold.
- A host and its clients must be of the same version: the host refuses protocol 1.
- Tests: `ScopePatchTest` (whole first, then only what changed; nothing changed writes nothing; `null` under the name the whole would use; a list of scopes whole; a field that changes kind drops its other name; `changed()` sends the whole; `setSilently` is not patched; a change after the tick goes in the next write); the host fixture `conformance/host/07-scope-patch.json` (the patch on the wire; the views of the fields left out stay; a handshake sends every view whole), which fails when a patch drops the children of the fields it did not write; the client fixture `conformance/client/13-scope-patch.json`, run by both bridges (merge, `null` removes, a whole scope replaces), which fails when the bridge replaces instead of merging. The protocol tests where the client's input was not taken now check that the view goes whole again (`host/05`: a value refused comes back as the host has it). The TypeScript `ViewBinding` test checks that the view's own scope, given back after a change in place (the reconnection clears the browser's error so), is kept: a whole scope replaced by itself had emptied it, and with patches nothing would have put it back. No test runs a write and a change on two threads at once: the argument above is the order of the stores.

## Differences from the Java framework

- None left on the wire: the id of a view is `"#"` in both since [0063](0063-one-wire-with-the-java-framework.md), and the patch mark is `"~": true`.
- A field can change while the host writes, so a field is marked as being stamped before its value changes. Java took the same mark (`STAMPING`), its ADR 0057.
- Java's `Scope.update()` is `Scope.changed()` here.

## Alternatives considered

- **Diff on the server against the last JSON sent.** It would catch changes inside values, but keeps a copy of every scope of every session and still writes the whole scope to throw most of it away. The fields already know what changed.
- **Deep diff of collections.** It would send one changed item of a list, at the cost of a comparison on the server and a patch interpreter in every client, for what rows as segments already give.
