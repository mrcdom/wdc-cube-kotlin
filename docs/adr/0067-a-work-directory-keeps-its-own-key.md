# 0067. A work directory keeps its own key

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0044](0044-the-store-calls-actions.md) (what the backend does without `security.jwt.secret`); amends [0014](0014-explicit-work-directory.md). Amended by [0179](0179-the-jwt-secret-rule-is-the-sign-ins.md): the host checks the key the file holds with the rule, as it checks a configured one, and the file is read as it is. Amended by [0180](0180-the-work-directory-is-the-frameworks.md): the kept key is the framework sign-in's `JwtSecretFile`. Amended by [0184](0184-the-configuration-is-versioned-and-the-secrets-are-local.md): `application.toml` is versioned, and the secret goes in `application.local.toml`.

## Context

`security.jwt.secret` signs the access tokens; the remote view's session ids and the key the instances of a cluster prove to each other are derived from it. Without it, the backend did not start, unless `security.insecure = true` said the run was a local one. Then it made a key at startup, in memory: a restart signed everyone out, the landing page warned of it, and `cluster.peers` was refused. That made two ways to run, one of them named "insecure" although the API was as protected as with a secret.

A random key the backend keeps for itself is as good as one set by hand, for one instance. What it must not be is lost at each restart, or shared by accident.

## Decision

- **Without `security.jwt.secret`, the backend uses the key of its work directory.** `JwtSecretRule.ofWorkDirectory` reads `config/jwt.secret`. When the file is missing, it makes a random key (48 bytes, as Base64), writes it to a temporary file of the same folder, on disk (`force`) and readable by its owner only where the file system has POSIX permissions, and gives it its name by a hard link, which fails when the name is taken: the file appears whole, and two starts at once keep the one written first. It logs a warning that names the file; every start after reads the same key, so the sessions outlive a restart. A name taken by what is not a file (a link to nothing, a folder) is refused.
- **The key the file holds follows the rule of a configured one** (`JwtSecretRule`): too short, empty, or the example's text, and the backend does not start, naming the file.
- **A configuration that exists but cannot be read fails the start** (`AppConfig.load`). It used to take every default: with a key of its own, an instance of a cluster would have started alone.
- **`security.insecure` is gone**, and with it the landing page's warning. There is one way to run, always secure.
- **A cluster needs the secret set.** A work directory's key is no other instance's, so `cluster.peers` without `security.jwt.secret` is refused before any key is made.
- **The file is local.** `.gitignore` leaves out `**/work/config/jwt.secret*` (the temporary file too, should a start die while writing it), as it does `application.toml`.

## Consequences

- A clone runs at once: no secret to make by hand for a local run, and `application.toml` itself is optional.
- On a file system without POSIX permissions (Windows), the file takes the folder's.
- Who can read `config/jwt.secret` can sign tokens: the work directory is to be kept as the configuration is. Deleting the file signs everyone out, as changing the secret does.
- A deployment of several instances, or one that recreates its work directory on each start (a container without a volume for it), sets `security.jwt.secret`: otherwise each start would make a new key.
