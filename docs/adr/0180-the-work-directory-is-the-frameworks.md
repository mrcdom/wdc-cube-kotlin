# 0180. The work directory is the framework's

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0014](0014-explicit-work-directory.md): the work directory and its folders are the framework's `WorkDir`. Amends [0067](0067-a-work-directory-keeps-its-own-key.md) and [0179](0179-the-jwt-secret-rule-is-the-sign-ins.md): the key a work directory keeps is the framework sign-in's `JwtSecretFile`. Amends [0117](0117-the-stores-small-forms-and-what-stays-as-it-is.md): an optional `config/application.local.toml` is read over `application.toml`. Amended by [0184](0184-the-configuration-is-versioned-and-the-secrets-are-local.md): `application.toml` is versioned, and the secrets go in `application.local.toml`.

## Context

ADR 0014 gave the backend an explicit work directory, with fixed folders: `config/`, `data/`, `log/`, `tmp/` and `deployment/`. The Store wrote it twice: `WorkDirectory`, in the backend, found the folder, and `StoreConfig` named the folders and made them. The configuration they read, `AppConfig`, was the Store's too, and so was the key a work directory keeps when no `security.jwt.secret` is configured (ADR 0067). An application that hosts the framework's sign-in needs all of it, and had to copy it.

## Decision

- **`WorkDir` is in `framework-domain`** (JVM, package `br.com.wdc.framework.domain.config`), beside `AppConfig`, which moves there from the Store.
  - `WorkDir.of(args, env, envName)` reads `--workdir=<folder>`, or the variable the application names, `env` is a map (`System.getenv()`); it refuses none and a folder that does not exist (`IllegalStateException`: `No work directory: start with --workdir=<folder> or set <envName>`, where the Store's `WorkDirectory` threw `IllegalArgumentException`). The value is taken as it is written, not trimmed; an empty `--workdir=` gives none, and the variable is read. Of two `--workdir=`, the last one counts.
  - `withoutArg(args)` gives back, as an array, what the host reads itself; `at(dir)` names one and reads or makes nothing, for a test.
  - `dir`, `configDir`, `dataDir`, `logDir`, `tmpDir` and `deploymentDir` name the fixed folders.
  - `load()` reads `config/application.toml` with `application.local.toml` over it, and makes `data/`, `log/` and `tmp/` when they are missing.
  - `AppConfig.load(file)` reads the file, then the `application.local.toml` beside it when there is one, whose keys win; one that cannot be read fails (`IllegalStateException`: `Failed to read config file: <path>`). `configFilePath` is the file it was read from and `configFileDir` its folder; `withOverride(key, value)` gives a copy with one key changed. There is no configuration without a file.
- **`JwtSecretFile` is in `framework-auth`**, beside the secret's rule (ADR 0179). `ensure(config)` gives the configured `security.jwt.secret`, trimmed, or, when there is none, the work directory's own, in the folder of `configFilePath`: `ofConfigFolder(configDir)` reads `config/jwt.secret`, or makes it on the first start (48 bytes from `SecureRandom`, in Base64), readable by its owner only, whole, and only if there was none, and logs a warning that names the file. The key the file holds is read as it is; the host checks it with the rule (ADR 0179).
- **The Store keeps `StoreConfig`** for its settings and its static access to the folders, made over a `WorkDir`. `StoreConfig.resolveWorkDir(args, env)` gives the folder of `--workdir=` (`WORKDIR_ARG`) or of its variable, `STORE_WORKDIR`, and `withoutWorkDir(args)` the rest. `Internals.setWorkDir(dir)` points every folder at a work directory and makes nothing; `Internals.load(dir)` points them and loads it, and `config` is what it loaded. The secret is kept as written; `JwtSecretFile.ensure` trims it. The backend checks the secret before it derives the mesh's keys, with `JwtSecretRule.require(JwtSecretFile.ensure(config))`. A start without a work directory prints the reason to the standard error and exits with code 2.
- **A local file over the configuration.** `config/application.toml` is local, ignored by git, beside the versioned model `application.example.toml`; an `application.local.toml` beside it, ignored by git too, is read over it when there is one. [0117](0117-the-stores-small-forms-and-what-stays-as-it-is.md) had one file only.

## Consequences

- An application gets the work directory, its folders, its configuration and the kept secret from the framework, under the Store's names.
- `deployment/` and `config/` are no longer made: `config/` has to be there with the configuration, and a missing `deployment/` serves no context.
- The backend configures its log from `config/logback.xml` before it reads its configuration, so the lines that name the configuration files go to the configured log; Logback makes `log/` when it writes there first. Without the file, a built-in configuration logs to the console only, at the same levels, and nothing is written to the work directory; the first line of the log says which (`Logging configured from …`).
