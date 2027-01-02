# 0184. The configuration is versioned, and the secrets are local

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0180](0180-the-work-directory-is-the-frameworks.md), [0067](0067-a-work-directory-keeps-its-own-key.md), [0176](0176-what-the-platform-shapes-after-the-review-of-the-deviations.md), [0117](0117-the-stores-small-forms-and-what-stays-as-it-is.md) and [0014](0014-explicit-work-directory.md): `config/application.toml` is versioned.

## Context

Until now `config/application.toml` was local and ignored by git, because it was where a secret went, and its versioned model was `application.example.toml`. Since [0180](0180-the-work-directory-is-the-frameworks.md), an `application.local.toml` beside it is read over it. So the secrets have a file of their own, and `application.toml` no longer has to hold any.

## Decision

- **`config/application.toml` is versioned.** It holds the configuration the repository runs with and nothing that must stay out of git: no password, no `security.jwt.secret`, no token, no path of one machine. It turns no development setting on.
- **`config/application.local.toml` holds the secrets,** what belongs to one machine, and the development settings (`server.cors.allowAll`, `server.sessionTtlSeconds = 0`). It is read over `application.toml`, its keys win, and git ignores it.
- **`config/application.example.toml` stays versioned, as the reference.** It lists every key with its default and explains it; no host reads it.
- The backend still does not start without `application.toml`, and every key still has a default.

## Consequences

- A fresh clone starts with no copy step. The key is kept in `config/jwt.secret` on the first start (ADR 0067), and several instances set `security.jwt.secret` in `application.local.toml`.
- A value added to `application.toml` is seen by everyone who pulls it. A secret put there by mistake would go into git, so the file's header says where secrets go.
- The Docker image is unchanged: its `entrypoint.sh` writes the container's own `application.toml` from the environment, and that file never goes into the image.
