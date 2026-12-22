# 0071. The sign-in's SCRAM is in the framework

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0012](0012-scram-sign-in.md). Completed by [0080](0080-the-sign-in-service-is-the-frameworks.md): `AuthenticationService`, `AuthResult`, `ChallengeResult` and `SecurityContext` are the framework's too.

## Context

[0012](0012-scram-sign-in.md) made the sign-in a SCRAM-SHA-256 exchange. Its computation lived in the Store's `:store-domain`:

- `Scram` and `ScramVerifier`: both sides of the exchange, and the stored form of a password;
- `CryptoProvider` and its implementations: `JceCryptoProvider` on the JVM and Android, and `JsCryptoProvider`, `WasmCryptoProvider` and `IosCryptoProvider`, which were the same pure-Kotlin code three times;
- `PasswordUtil`, the old MD5 digest the key derivation starts from;
- `PasswordVerifiers`, which makes a verifier with a random salt, in `:store-persistence`.

Nothing in them is about the Store. Another application that signs its users in the same way had to copy them. Java keeps them in its framework (`framework.api.security`: `Scram`, `ScramVerifier`, `CryptoProvider`, `JceCryptoProvider`, `PasswordUtil`).

## Decision

- **`framework-api` holds the SCRAM, in `br.com.wdc.framework.api.security`**, as in Java: `Scram`, `ScramVerifier`, `CryptoProvider` (with `CryptoProvider.BEAN`) and `PasswordUtil` in common code; `JceCryptoProvider` and `PasswordVerifiers` for the JVM and Android (a `jvmCommon` source set). `framework-api` already reaches every client and the server, and it needs nothing new: the base-36 digest uses `bignum`, which `framework-commons` brings.
- **One pure-Kotlin provider, `PortableCryptoProvider`, for JS, wasmJs and iOS.** The three copies are gone. It is in common code, and `PortableCryptoProviderTest` runs it on every target, the JVM too: against the published answers of MD5, SHA-256 and HMAC-SHA256 (RFC 4231) and, for every key size from 1 to 130 bytes, against the platform's provider (on the JVM, the JCE).
- **A key longer than a block gave a wrong HMAC.** The three copies hashed such a key to 32 bytes and then read 64 from it: past its end, which throws on wasmJs and iOS and reads garbage on JS. It is now padded after the hash (RFC 2104). The Store never used such a key (its keys are at most 44 bytes), but the framework's provider promises the JCE's answers for any key.
- **`Scram.respond` takes the challenge's parts, as in Java:** `respond(userName, password, nonce, saltBase64, iterations)`. A challenge out of bounds is refused with `IllegalArgumentException` (it was a `BusinessException`, which `framework-api` does not know). The login screen shows the same connection error for both.
- **What stays in the Store:** `ChallengeResult`, the answer of its `AuthenticationService`, with an extension `Scram.respond(userName, password, challenge)`; `AuthenticationService`, `SecurityContext` and `Role`.
- **Tests:** `ScramTest` moves with the code and runs on the JVM, JS, wasmJs and iOS; the Store's SCRAM tests stay, now expecting `IllegalArgumentException`.

## Consequences

- An application signs its users in with the framework's SCRAM without copying it, on every platform.
- The Store and its clients import the classes from `br.com.wdc.framework.api.security`. Part of 0.6.0, which has not been released.
- Java keeps `PasswordVerifiers` in `framework.domain.security`, next to its `AuthenticationService`. Here it sits with what it uses, `Scram`, `ScramVerifier`, `PasswordUtil` and `JceCryptoProvider`; Java is asked to do the same (relato 8.32). Where `AuthenticationService` and `SecurityContext` live (in the framework in Java, in the Store here) is left to the final comparison of the two.
