# 0100. The idempotent writes' owner and digest are Java's

- **Date:** 2026-12-23
- **Status:** Accepted

## Context

A write carried out once per call ([ADR 0024](0024-a-call-is-carried-out-once.md)) keeps its answer under a key of the caller and the call. The comparison of 2026-12-23 found two details of that key written differently in the two frameworks, for no reason of the platform: an anonymous caller was `anon:<X-Client-Id>` here and `client:<X-Client-Id>` in Java, and a long call or a body went by its SHA-256 in Base64 here and in hexadecimal in Java. It also found two names of the remote host that differ: Kotlin's `RemoteApplicationRegistry.flushSoon` against Java's `triggerImmediateFlush`, and whether a session outlives its connection asked of the application (`RemoteApplication.keepsSessionWithoutConnection`) against a rule of Java's registry (`keepsWithoutConnection(app)`, a signed-in user's). The project owner chose to align each on the better form.

## Decision

- **An anonymous caller is `client:<X-Client-Id>`**, as in Java: the client part of the key is the same with a principal (`user:<id>/client:<X-Client-Id>`) and without one. The two still never meet, as only a principal's key starts with `user:`.
- **A digest is the SHA-256 in hexadecimal**, as Java writes it, in the key of a long call (`sha256:<hex>`) and of a body.
- **The remote host keeps Kotlin's two names, and Java takes them.** Java's `triggerImmediateFlush` waits a minimum gap before it wakes the flush, so it is a flush soon, not an immediate one. Asking the application whether its session outlives its connection lets each application say it, where Java's registry decides it from `isAuthenticated()`. The next report to Java asks for both.

## Consequences

- A key kept before the upgrade is not found after it: a copy of a write sent across a restart of the server is already not found, as the keys are kept in memory.
- The two frameworks write the same key for the same call.
