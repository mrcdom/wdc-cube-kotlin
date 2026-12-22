# 0077. Each scope declares the id of its client component

- **Date:** 2026-12-22
- **Status:** Accepted.

## Context

A remote client draws each view with the component registered under the view's id: `"<id>:<n>"`, where the id names the component and `n` the instance. The Kotlin host took those ids from a catalog the application gave it, `vids: Map<KClass<out Scope>, String>`, built from a `VID` each Store scope declared, plus the ids of the framework's generic dialogs, which only the application could give. The host checked the catalog when a session was made: two scopes with one id, or one with the browser's, were refused.

The Java framework has no catalog: each scope declares `public static final String CLASS_ID`, and the host reads it by reflection (a `ClassValue`) the first time it draws the class. It refuses, per session, a class that declares the id another class was drawn under, or the browser's (its `RemoteApplicationSupport.viewOf`), and its `ViewContractTest` walks the Store's scopes and finds a repeated id at build time. The framework's dialogs declare their ids themselves.

The two frameworks are to show the same architecture. When the user chose the Java way, the remote host was taken to need a catalog in Kotlin for want of reflection; it does not: the host runs only on the JVM. The user chose to have no catalog, as in Java.

## Decision

**Each scope declares the id of the client component that draws it, and the remote host reads it by reflection, as in the Java framework.**

- **The declaration.** A scope class that a remote client draws declares `companion object { const val CLASS_ID = "…" }`, 12 hex digits by convention (the host does not check the form; the Store's test does). A `const val` of a companion is a static field of the class on the JVM, the same field Java reads. The Store's scopes' `VID` is now `CLASS_ID`, with the same values, which were already Java's.
- **The dialogs.** `ConfirmScope` and `AlertScope` declare theirs, the Java ones: `5d1c8e3a9f27` and `a84f2b6c03d9` (they were `3c7f1a9d5e20` and `a1e27b04c9d6`, which the Store gave). Both clients draw them under the new ids.
- **No catalog.** `RemoteApplicationSupport` no longer takes `vids`. `RemoteApplicationSupport.classIdOf(type)` reads a class's `CLASS_ID` once (a `ClassValue`) and fails naming the class when it declares none.
- **The check, per session.** The first time a session draws a class, it records the class under its id, the browser's (`BrowserScope.CLASS_ID`) recorded from the start. A class that declares an id another class holds is refused, naming both: the client would draw it with the other's component. The check is per session, as in Java: two applications in one process may use one id for two classes of their own.
- **At build time.** The Store's `ScopeClassIdTest` walks every concrete scope class of the presentation, from where its classes are, plus the framework's dialogs, and fails on an id that is missing, not 12 hex digits, repeated, or the browser's. A new scope is checked without being listed.

## Consequences

- An application keeps no list of its scopes for the remote host; a scope's id sits next to its fields, as in Java.
- A repeated id is no longer refused when the session is made, but when the class is drawn, as a missing one already was. The refusal fails the answer that draws the class: the server logs it, naming the class (and the other one), the client gets no toast, and that session's answers keep failing while the scope stays on its screen. A test that walks the application's scopes, like the Store's, finds it at build time; an application without one finds it there, in its log.
- The dialogs' ids changed on the wire: a client built before this change draws no dialog. Both clients of this repository changed with it; the remote protocol's version does not, since 0.6.0, which brings version 2, is not out.
- The host reads a field by reflection, which only a JVM host can do: the host is JVM-only already.
- The local technologies (Compose, the native views) do not use the ids; nothing changes for them.
- A public static `CLASS_ID` is also found on a superclass, as in Java: a subclass that declares none is drawn with its parent's component, and refused if the parent is drawn too. No Store scope is open; a subclass drawn remotely declares its own.
