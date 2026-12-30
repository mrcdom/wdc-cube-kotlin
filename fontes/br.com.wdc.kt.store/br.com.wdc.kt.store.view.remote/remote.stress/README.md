# remote.stress

Load test of the remote view (`:view-remote-stress`): virtual clients that speak the remote protocol as a browser does, with no browser. Each one asks the host for a session id of its own (`GET /api/session/init`, as a tab that holds none does), opens the WebSocket (`/dispatcher/<route>`, the id's part before the dot), makes the handshake (ECDH P-256, the protocol version, the whole session id, `newPage`), sends the first message after it (a keep-alive with an empty `storage`), whose answer brings the screen, signs in with the password ciphered, and then fires the events of the Store's views by their codes, following the scopes and the `releasedViews` the host sends. It knows the views by the `CLASS_ID` each scope declares, the presentation's and the framework's dialogs' (it reaches them, and the protocol version, through [`remote.host`](../remote.host/)), and nothing of React: any client of the protocol is driven the same way.

It runs against a backend that is up, and it **writes purchases** into that backend's database. All its clients come from one address, which the backend gives a share of the remote sessions (`[server] sessionsPerAddress`, 50 live sessions, and `sessionInitsPerMinute`, 60 a minute, by default): for more clients than that, set both to `0` in the backend's `config/application.toml` while the test runs.

## Running

From `fontes/`, with the backend running (`./gradlew :backend:run`):

```bash
./gradlew :view-remote-stress:run --args="--url=http://localhost:8080"
./gradlew :view-remote-stress:run --args="--url=http://localhost:8080 --clients=50 --duration=120"
```

| Option | Default | What it is |
|---|---|---|
| `--url=URL` | `http://localhost:8080` | The backend's address |
| `--clients=N` | 10 | Virtual clients |
| `--duration=N` | 60 | Seconds of measurement, after the warm-up |
| `--rampup=N` | 5 | Seconds over which the clients are started, one after the other |
| `--warmup=N` | 5 | Seconds at the start whose actions are not counted |
| `--think=N` | 500 | Milliseconds between scenarios (±50%, at random) |
| `--user=NAME:PASS` | — | One more user to sign in as; the clients take turns over the users, and `admin:admin` is always the first |
| `--help`, `-h` | | The options |

## What a client does

Each client connects and then runs, until the time is up, one scenario after the other, picked at random (`ActionScenario.kt`), connecting again if its socket dropped:

- **full-shopping** — signs in, opens a product, adds it to the cart, changes a quantity, buys, goes back from the receipt, signs out;
- **browse-only** — signs in, turns the pages of the purchases panel, opens a product and comes back, signs out;
- **rapid-navigation** — signs in and goes quickly between products, the home and the cart, then signs out.

At the end it prints a report: the actions and errors counted, the throughput, the error rate, the connection time (average and 95th percentile) and, for each action, how many ran and how long the host took to answer (`MetricsCollector.kt`). The log goes to the console (`src/main/resources/logback.xml`).

## Files

```
src/main/kotlin/br/com/wdc/store/view/remote/stress/
├── StressRunner.main.kt   the entry point: the options
├── StressConfig.kt        the configuration and its defaults
├── StressRunner.kt        starts the clients over the ramp-up, waits, stops them, makes the report
├── VirtualClient.kt       one client of the protocol: session id, WebSocket, handshake, cipher, events, scopes
├── ActionScenario.kt      the scenarios, and the vids and event codes they use
└── MetricsCollector.kt    what is measured, and the report
```
