# work

The backend's **work directory** in development.

The backend does not start without knowing its work directory: it is given with the `--workdir=<folder>` argument or the `STORE_WORKDIR` environment variable. `./gradlew :backend:run` passes this folder (another one: `-Pworkdir=/path`). Everything the service reads from and writes to disk comes from it:

| Folder | Purpose | In git |
|---|---|---|
| `config/` | The configuration and its supporting files: `application.toml` (local), `application.local.toml` (optional, local, read over it), `application.example.toml` (the template, with every key) and `logback.xml` (the log) | the defaults, yes; `application.toml` and `application.local.toml`, no |
| `data/` | Local data reused across restarts — the default H2 database | no |
| `log/` | The log file and its rotations, as `config/logback.xml` says | no |
| `tmp/` | Temporary files created while running | no |
| `deployment/` | Each subfolder is a static resource context the server publishes (`compose/` → `/compose/`). The web frontends' `deploy.sh` scripts copy here | only the skeleton |

To get started: copy `config/application.example.toml` to `config/application.toml`; without the file the backend does not start. Every key in it has a default (H2 database in `data/`, …). An `application.local.toml` beside it, when there is one, is read over it: its keys win (a place for the secrets, also ignored by git). Without `security.jwt.secret`, the first start makes a random key and writes it to `config/jwt.secret` (local, ignored by git, readable by its owner only); every start after reads it, so the sessions outlive a restart. Several instances (`cluster.peers`) need `security.jwt.secret` set, the same on each — a random value of at least 32 bytes (`openssl rand -hex 32`); the backend refuses a shorter one, and the example's own text.

The directory must exist, with `config/application.toml`; the missing `data/`, `log/` and `tmp/` are created on startup.
