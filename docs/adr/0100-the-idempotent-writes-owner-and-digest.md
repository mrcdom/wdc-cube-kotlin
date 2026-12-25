# 0100. The idempotent writes' owner and digest

- **Date:** 2026-12-23
- **Status:** Accepted

## Context

A write carried out once per call ([ADR 0024](0024-a-call-is-carried-out-once.md)) keeps its answer under a key of the caller and the call. A review of 2026-12-23 weighed two details of that key: an anonymous caller was `anon:<X-Client-Id>`, and a long call or a body went by its SHA-256 in Base64. It also weighed two parts of the remote host: the name `RemoteApplicationRegistry.flushSoon`, against one such as `triggerImmediateFlush`, and whether a session outlives its connection asked of the application (`RemoteApplication.keepsSessionWithoutConnection`), against a rule of the registry (a signed-in user's). The project owner chose the better form of each.

## Decision

- **An anonymous caller is `client:<X-Client-Id>`**: the client part of the key is the same with a principal (`user:<id>/client:<X-Client-Id>`) and without one. The two still never meet, as only a principal's key starts with `user:`.
- **A digest is the SHA-256 in hexadecimal**, in the key of a long call (`sha256:<hex>`) and of a body.
- **The remote host keeps its two names.** The flush waits a minimum gap before it wakes, so it is a flush soon, not an immediate one. Asking the application whether its session outlives its connection lets each application say it, where a rule of the registry would decide it from whether the user is signed in.

## Consequences

- A key kept before the upgrade is not found after it: a copy of a write sent across a restart of the server is already not found, as the keys are kept in memory.
