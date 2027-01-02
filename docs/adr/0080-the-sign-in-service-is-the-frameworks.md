# 0080. The sign-in service is the framework's

- **Date:** 2026-12-22
- **Status:** Accepted. Completes [0071](0071-the-sign-in-s-scram-is-in-the-framework.md): after the SCRAM computation, the service that runs the sign-in. The service's implementation and the session actions are the framework's since [0138](0138-sign-in-and-sessions-are-modules-of-the-framework.md), and the address-signing key is the Store's own action there, no longer in the sign-in's answer: it comes from a bean of its own (`IntentSignKeys.BEAN`), which the Store installs together with the sign-in service, no longer from the service itself.

## Context

ADR 0071 moved the SCRAM-SHA-256 computation (`Scram`, `ScramVerifier`, `CryptoProvider`) to `framework-api`. The service that runs the sign-in with it stayed in the WDC Store (`:store-domain`, `br.com.wdc.store.domain.security`): `AuthenticationService`, its results `AuthResult` and `ChallengeResult`, and `SecurityContext`, the user and the roles an access token stands for. Nothing in them is the Store's own: in the framework, another application signs its users in on the same contract.

One field is the Store's: `AuthResult` carries `intentSignKey`, the per-user key the Store's Compose web and native web clients sign their addresses with, made by the server and handed out at the sign-in. Another application's clients may sign their addresses some other way.

## Decision

**The sign-in service is the framework's.**

- `AuthenticationService`, `AuthResult`, `ChallengeResult` and `SecurityContext` move to `framework-domain`, package `br.com.wdc.framework.domain.security` (the two results stay top-level types, as they were). Their members are unchanged, but for `intentSignKey`, which leaves `AuthResult`.
- **The address-signing key stays the Store's** (`IntentSignKeys`, in `:store-domain`): one per user, made on the first sign-in and kept. The Store's `AuthenticationServiceImpl` implements it, and the session actions take it from the sign-in service itself (no bean of its own, so a session and its key never come from two services), before they open the session, and hand it out next to the tokens, as before. The session (`AccessContext`) no longer carries the key, which nothing on the server read. The wire does not change: `SignedIn.intentSignKey` is still there.
- `Scram.respond(userName, password, challenge)`, the client's side for a `ChallengeResult`, stays in the Store. Here `framework-domain` does not depend on `framework-api`, where `Scram` is, and this change does not add that dependency to carry one helper.
- `Role` stays in the Store: the roles are the application's.

## Consequences

- Another application implements `AuthenticationService` and gets the same sign-in contract as the Store, with SCRAM from `framework-api`; its session actions are its own.
- `framework-domain`'s ABI grows by the four types; the Store's code imports them from the framework.
- The service keeps its shape: the results are top-level types, the user's stamp stays in the user repository (`UserRepositoryImpl.sessionStampOf`), `SecurityContext` is `Externalizable`, and a renewal's `serverSignature` is empty.
