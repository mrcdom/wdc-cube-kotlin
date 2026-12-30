# 0160. A sign-in fits in seven statements, and its answer greets the user read last

- **Date:** 2026-12-30
- **Status:** Accepted; amends [0031](0031-sign-in-attempts-are-counted-before-they-are-judged.md) (how a new session is checked against the user)

## Context

A sign-in that succeeded, kept signed in, asked the database ten statements, and its challenge three:

- the challenge read the user, stored the nonce, and read the nonce back for its expiry;
- the failure was counted ahead ([0031](0031-sign-in-attempts-are-counted-before-they-are-judged.md)) by a read of the account's row and, with none kept, an insert;
- the session was checked against the user three times after it was stored: its login and roles (`AccessContextCache.createSession`), then the whole user again, for the password (`AuthenticationServiceImpl.login`, `AuthUser.sameAs`), each with a read of its own, and the answer read the user once more to greet them (`SessionApiImpls`).

Each read of the user after the session was stored guards the same race: a change of the user committed while the session was being made ended the sessions it found, and this one was not there yet. One read after the session is stored covers it; a change committed after that read finds the session and ends it.

## Decision

**A successful sign-in asks seven statements, and its challenge two.**

1. The failure counted ahead. An account with no failure kept has its first counted by one `INSERT … ON CONFLICT DO NOTHING` (jOOQ writes it as a `MERGE` on H2), with nothing to check; an account with a row goes on as before, a read and an `UPDATE` conditioned on what it read (`LoginThrottle.attempt`). A conflict that H2 reports as a violation, when two first attempts meet, falls back to the read.
2. The user, by its login.
3. The nonce used up: one `DELETE` conditioned on the user and the expiry, as before (a refused one takes a second `DELETE`, so it is gone either way).
4. The count cleared.
5. The session stored.
6. **The user read once more, and compared on everything but the name** (`AuthUser.sameAs`: the id, the login, the roles, the verifier and the stamp), in `AccessContextCache.createSession`, which now takes the `AuthUser` the proof was checked against. A session made across any change of the user is ended as it is made, and the sign-in refused with the answer wrong credentials get (the count of failures was already cleared, so it is not counted as one).
7. The persistent sign-in.

**The answer greets the user read last**, with no read of its own: the service hands the session actions the user its last read found (`AuthenticationServiceImpl.signIn`, `renew` and `resume`, internal to `framework-auth`, beside `login`, `refresh` and `loginWithPersistentToken`, which answer the `AuthResult` as before). A renewal and a sign-in by persistent token greet so too. The actions that open a session (the sign-in, the resume, the renewal) and the session query therefore run over the framework's own service: a service in `AuthenticationService.BEAN` that is not `AuthenticationServiceImpl` is refused by them before any session opens, as it already was by the read of its users. The challenge and the sign-out still go through the service by its interface, so a host may wrap it for them.

**The challenge** stores the nonce with its expiry and answers that expiry (`NonceStore.generate` answers `Issued(nonce, expiresAt)`, to the microsecond, which a `TIMESTAMP` keeps whole), without reading it back.

`SignInStatementsTest` (`:store-tests`, on H2 and on PostgreSQL) counts them: two for the challenge, seven for the sign-in, two of them reads of the user and one the nonce's `DELETE`.

## Consequences

- Every rule of the sign-in holds: the per-address limit, the per-account wait counted before the proof is judged, the nonce bound to the user and used once, the same work for every refusal, the session made only with what the user is, the persistent sign-in made for the stamp the proof was checked against. The intent key is the Store's own action after the sign-in ([0138](0138-sign-in-and-sessions-are-modules-of-the-framework.md)), and is not counted here.
- A renewal reads the user twice (before its `UPDATE`, for the login and roles it stores, and after it), where it read three times; a sign-in by persistent token reads it twice, where it read four times.
- A `login` with `persistent = false` takes six statements (the `SignIn` action always keeps the user signed in); one whose account has failures kept takes nine (the insert that finds the row, then the read and the conditioned `UPDATE`).
- `AccessContextCache.createSession` takes the user as read (`AuthUser`) instead of its id, login and roles; `NonceStore.generate` answers `Issued`.

## Alternatives considered

- **Count a failure only once the proof is wrong**: two statements fewer on a success, and attempts sent together would all pass the check before any is counted, which [0031](0031-sign-in-attempts-are-counted-before-they-are-judged.md) closed.
- **Use the nonce up with `DELETE … RETURNING` and check it in the application**: one statement on a refused nonce too, where the conditioned `DELETE` takes two; a successful sign-in takes one either way, and the conditioned `DELETE` keeps the check in the statement that takes the nonce.
