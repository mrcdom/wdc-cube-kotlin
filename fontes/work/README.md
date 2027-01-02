# work

The backend's **work directory** in development.

The backend does not start without knowing its work directory: it is given with the `--workdir=<folder>` argument or the `STORE_WORKDIR` environment variable. `./gradlew :backend:run` passes this folder (another one: `-Pworkdir=/path`). Everything the service reads from and writes to disk comes from it:

| Folder | Purpose | In git |
|---|---|---|
| `config/` | The configuration and its supporting files: `application.toml` (the configuration the repository runs with: no secret, nothing of one machine, no development setting), `application.local.toml` (optional, read over it: the secrets, what belongs to one machine and the development settings), `application.example.toml` (the reference, with every key and its default, read by no host) and `logback.xml` (the log) | yes, but `application.local.toml` |
| `data/` | Local data reused across restarts — the default H2 database | no |
| `log/` | The log file and its rotations, as `config/logback.xml` says | no |
| `tmp/` | Temporary files created while running | no |
| `deployment/` | Each subfolder is a static resource context the server publishes (`compose/` → `/compose/`). The web frontends' `deploy.sh` scripts, and the TypeScript remote client's build (`remote.react.typescript/`), copy here; the landing page at `/` lists them | only the skeleton |

`config/application.toml` is versioned: it holds no secret, nothing of one machine and no development setting; without the file the backend does not start. Every key has a default (H2 database in `data/`, …), listed in `config/application.example.toml`. The secrets, what belongs to one machine and the development settings (`server.cors.allowAll`, `server.sessionTtlSeconds = 0`) go in `config/application.local.toml`: when there is one, it is read over `application.toml`, its keys win, and git ignores it. Without `security.jwt.secret`, the first start makes a random key and writes it to `config/jwt.secret` (local, ignored by git, readable by its owner only); every start after reads it, so the sessions outlive a restart. Several instances (`cluster.peers`) need `security.jwt.secret` set in `application.local.toml`, the same on each — a random value of at least 32 bytes (`openssl rand -hex 32`); the backend refuses a shorter one, and the example's own text.

The directory must exist, with `config/application.toml`; the missing `data/`, `log/` and `tmp/` are created on startup.
