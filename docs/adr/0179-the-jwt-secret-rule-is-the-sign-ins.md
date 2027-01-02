# 0179. The JWT secret's rule is the sign-in's, in the framework

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0035](0035-a-login-is-one-users-however-it-is-typed.md): the rule for the secret moves from the Store's backend to `framework-auth`. Amends [0067](0067-a-work-directory-keeps-its-own-key.md): the host checks the key a work directory keeps. Amended by [0180](0180-the-work-directory-is-the-frameworks.md): the kept key moves there too.

## Context

ADR 0035 made a rule for `security.jwt.secret`: at least 32 bytes, and not the text the example configuration shows. It put `JwtSecretRule` in the Store's backend, the one host that checks it before it starts. The rule protects the framework's sign-in, though: `AuthSettings` takes the secret that signs the tokens, and any application that made one with a short secret, or with an example it copied, signed in with no rule at all. The Store's own tests built the settings without it too.

## Decision

- **`JwtSecretRule` is in `framework-auth`**, beside the sign-in it protects. `require(secret, *alsoPublic)` gives the secret back, or throws `IllegalStateException` saying how to make one (`set [security] jwt.secret in config/application.local.toml`, with `openssl rand -hex 32`); the text names the key and the rule, never the value. A blank secret is refused too.
- **`AuthSettings` applies it.** Its constructor refuses a secret that breaks the rule. So every application that makes a sign-in gets the rule without calling it.
- **The public text the framework refuses is its own example configuration's** (`a-long-random-secret`, `JwtSecretRule.PUBLIC_TEXTS`, internal to the module: the text of `work/config/application.example.toml`), and no application's. An application whose configurations show, or once showed, other examples refuses them too, with `JwtSecretRule.require(secret, *itsExamples)`. The Store's configurations show the framework's example only, so its backend adds none.
- **A host that derives other keys from the secret may check it itself, first.** The Store's backend derives the mesh's key and the remote sessions' key from it. It calls `JwtSecretRule.require(JwtSecretFile.ensure(config))` in `BusinessContext.jwtSecretOf`, before the database is opened, and the settings check again. A refusal stops the start as `Failed to configure store backend context`, with the rule's text as its cause.
- **The key a work directory keeps for itself stays the Store's for now**, as `JwtSecretFile`: what was `JwtSecretRule.ofWorkDirectory`. The host checks a key the file holds as it checks a configured one, with `JwtSecretRule.require` over what `JwtSecretFile.ensure` gives. ([0180](0180-the-work-directory-is-the-frameworks.md) moves it to the framework.)

## Consequences

- The Store's backend no longer has a copy of the rule.
- An application cannot sign in with a short secret, an empty one, or the example's text. The tests that make the settings use a secret of 32 bytes or more that is no example.
- The test that the example configuration shows a text the rule refuses stays with the Store, whose file it reads (`BackendSecretTest`, which also checks that a start refused for its secret writes nothing to `data/`).
