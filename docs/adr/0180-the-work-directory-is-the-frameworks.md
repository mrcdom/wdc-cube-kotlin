# 0180. The work directory is the framework's

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0014](0014-explicit-work-directory.md): the work directory and its folders are the framework's `WorkDir`. Amends [0067](0067-a-work-directory-keeps-its-own-key.md) and [0179](0179-the-jwt-secret-rule-is-the-sign-ins.md): the key a work directory keeps is the framework sign-in's `JwtSecretFile`.

## Context

ADR 0014 gave the backend an explicit work directory, with fixed folders: `config/`, `data/`, `log/`, `tmp/` and `deployment/`. The Store wrote it twice: `WorkDirectory`, in the backend, found the folder, and `StoreConfig` named the folders and made them. The configuration they read, `AppConfig`, was the Store's too, and so was the key a work directory keeps when no `security.jwt.secret` is configured (ADR 0067). An application that hosts the framework's sign-in needs all of it, and had to copy it.

## Decision

- **`WorkDir` is in `framework-domain`** (JVM, package `br.com.wdc.framework.domain.config`), beside `AppConfig`, which moves there from the Store.
  - `WorkDir.of(args, env, envName)` reads `--workdir=<folder>`, or the variable the application names, and refuses none and a folder that does not exist (`IllegalStateException`, where the Store's `WorkDirectory` threw `IllegalArgumentException`). Of two `--workdir=`, the last one counts.
  - `withoutArg(args)` gives back what the host reads itself; `at(dir)` names one and reads or makes nothing, for a test.
  - `dir`, `configDir`, `dataDir`, `logDir`, `tmpDir` and `deploymentDir` name the fixed folders.
  - `load()` reads `config/application.toml` and makes `data/`, `log/` and `tmp/` when they are missing.
  - `AppConfig.file` is the file a configuration was read from.
- **`JwtSecretFile` is in `framework-auth`**, beside the secret's rule (ADR 0179). `ensure(config)` gives the configured `security.jwt.secret`, trimmed, or, when there is none, the work directory's own: `ofConfigFolder(configDir)` reads `config/jwt.secret`, or makes it on the first start (48 bytes from `SecureRandom`, in Base64), readable by its owner only, whole, and only if there was none. The key the file holds is read as it is; the host checks it with the rule (ADR 0179).
- **The Store keeps `StoreConfig`** for its settings and its static access to the folders, made over a `WorkDir`. `StoreConfig.resolveWorkDir(args)` reads its variable, `STORE_WORKDIR`. `Internals.setWorkDir(dir)` points every folder at a work directory and makes nothing; `Internals.loadConfig()` loads it. The backend checks the secret before it derives the mesh's keys, and takes the work directory's key through `JwtSecretFile.ofConfigFolder`.
- **One configuration file, as [0117](0117-the-stores-small-forms-and-what-stays-as-it-is.md) decided.** The work directory reads `config/application.toml` alone: the local file, ignored by git, beside the versioned model `application.example.toml`.

## Consequences

- An application gets the work directory, its folders, its configuration and the kept secret from the framework, under the Store's names.
- `deployment/` and `config/` are no longer made: `config/` has to be there with the configuration, and a missing `deployment/` serves no context.
- The backend reads its configuration before it configures its log, since reading it makes `log/`: the line that names the configuration file goes to the default log.
