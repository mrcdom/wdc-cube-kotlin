# 0080. The sign-in service is the framework's

- **Date:** 2026-12-22
- **Status:** Accepted. Completes [0071](0071-the-sign-in-s-scram-is-in-the-framework.md): after the SCRAM computation, the service that runs the sign-in.

## Context

ADR 0071 moved the SCRAM-SHA-256 computation (`Scram`, `ScramVerifier`, `CryptoProvider`) to `framework-api`, as in Java. The service that runs the sign-in with it stayed in the WDC Store (`:store-domain`, `br.com.wdc.store.domain.security`): `AuthenticationService`, its results `AuthResult` and `ChallengeResult`, and `SecurityContext`, the user and the roles an access token stands for. Java has them in its framework (`framework.domain`, package `br.com.wdc.framework.domain.security`: `AuthenticationService`, with `AuthResult` and `ChallengeResult` as records nested in it, and `SecurityContext`), so another application signs its users in on the same contract. Nothing of the platform keeps them apart.

One field differs: Kotlin's `AuthResult` carries `intentSignKey`, the per-user key the Store's Compose web and native web clients sign their addresses with, made by the server and handed out at the sign-in. Java's web clients (TeaVM, Vaadin) sign their addresses too, but with a secret of their own page or instance, and its `AuthResult` has no such key.

## Decision

**The sign-in service is the framework's.**

- `AuthenticationService`, `AuthResult`, `ChallengeResult` and `SecurityContext` move to `framework-domain`, package `br.com.wdc.framework.domain.security`, the package Java has them in (here the two results stay top-level types, as they were). Their members are unchanged, but for `intentSignKey`, which leaves `AuthResult`.
- **The address-signing key stays the Store's** (`IntentSignKeys`, in `:store-domain`): one per user, made on the first sign-in and kept. The Store's `AuthenticationServiceImpl` implements it, and the session actions take it from the sign-in service itself (no bean of its own, so a session and its key never come from two services), before they open the session, and hand it out next to the tokens, as before. The session (`AccessContext`) no longer carries the key, which nothing on the server read. The wire does not change: `SignedIn.intentSignKey` is still there.
- `Scram.respond(userName, password, challenge)`, the client's side for a `ChallengeResult`, stays in the Store. Here `framework-domain` does not depend on `framework-api`, where `Scram` is, and this change does not add that dependency to carry one helper; Java's `framework.domain` does depend on its `framework.api`, and has no such helper (its client passes the challenge's parts).
- `Role` stays in the Store: the roles are the application's.

## Consequences

- Another application implements `AuthenticationService` and gets the same sign-in contract as the Store, with SCRAM from `framework-api`; its session actions are its own.
- `framework-domain`'s ABI grows by the four types; the Store's code imports them from the framework.
- What still differs from Java, for the names pass and report 8.39: the Store's per-user address-signing key, which its Compose web and native web clients take from the server (Java's clients make their own secret); the results as top-level types (nested records in Java); Java's `userStamp(userId)` on the service, which Kotlin keeps in the user repository; Kotlin's `SecurityContext` is `Externalizable`, Java's is not; and a renewal's `serverSignature`, empty here and `null` in Java.
