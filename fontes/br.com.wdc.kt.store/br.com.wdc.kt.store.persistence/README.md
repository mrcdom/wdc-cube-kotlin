# persistence

The WDC Store persistence layer: how data is stored on the server. It implements the contracts of [store-domain](../br.com.wdc.kt.store.domain/) — the repositories and the transaction service — and is reached only inside the server: the clients call the actions ([`:store-api-client`](../br.com.wdc.kt.store.api.client/README.md) → [`:store-api-rest`](../br.com.wdc.kt.store.api.rest/README.md) → [`:store-api-impl`](../br.com.wdc.kt.store.api.impl/README.md)), and the repositories are not served over HTTP ([ADR 0047](../../../docs/adr/0047-the-repositories-are-not-served-over-http.md)).

## Subprojects

| Subproject | Gradle project | Platform | Role |
|---|---|---|---|
| [persistence.impl/](persistence.impl/) | `:store-persistence` | JVM | Repositories over jOOQ (H2 and PostgreSQL), schema classes, authentication, the products' image cache |

```mermaid
graph LR
    CLI["store-api-client<br/>(Compose, native)"] -- "HTTP" --> REST["store-api-rest"]
    REST --> ACT["store-api-impl"]
    PRES["presentation on the server<br/>(remote view)"] --> ACT
    ACT --> IMPL["persistence.impl"]
    IMPL --> DB[("H2 / PostgreSQL")]
```

The database schema and migrations live in [store-scripts](../br.com.wdc.kt.store.scripts/).

See the [persistence architecture](../../../docs/architecture-persistence.md).
