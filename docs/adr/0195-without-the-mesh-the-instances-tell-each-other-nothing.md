# 0195. Without the mesh, the instances tell each other nothing

- **Date:** 2027-01-01
- **Status:** Accepted. Amends [0017](0017-mesh-between-instances.md) (PostgreSQL's `LISTEN`/`NOTIFY` is no longer the fallback) and [0185](0185-the-backend-starts-in-the-reference-shape.md) (the session-end notices without a mesh) Without the mesh the events are `SessionEvents.NONE`: [0197](0197-the-task-routes-the-session-events-and-the-cors-settings-in-the-reference-form.md).

## Context

ADR 0017 made the mesh between the instances the way they tell each other what ended, and kept PostgreSQL's `LISTEN`/`NOTIFY` (`PostgresSessionEvents`) as the fallback without a mesh; ADR 0185 kept it as a deviation from the reference implementation of this design, which tells nothing without the mesh. The mesh works on any database, H2 included, and also carries what the database channel never did: the product images that change and the remote view sessions that move. The second channel was more code and one more path to test, on one database only, and it covered only a deployment that had not configured its mesh.

## Decision

- **`PostgresSessionEvents` is removed**, with its wiring in `StoreRepositoryBootstrap.initializeSecurity` and its tests (`SessionEventsTest.aSessionEndedOnOneInstance_isRefusedByAnother_soon`, `RemoteViewOnAnotherInstanceTest.onPostgreSQL_theDatabaseTellsTheOtherInstance`). The persistence module no longer compiles against the PostgreSQL driver.
- **The session events are the mesh's** (`cluster.sessionEvents`) when `cluster.peers` names the instances, and **none otherwise** (`SessionEvents.LOCAL`, the reference's `SessionEvents.NONE`), on any database.

## Consequences

- Without the mesh, a copy of a session already held stays valid until its access token expires (30 minutes); a remote view is signed out only on the instance that made the change; an image is dropped only by the instance that saved it. `docs/running-several-instances.md` says so.
- Several instances configure their mesh, whatever their database.
- `SessionEventsTest.withoutEvents_anotherInstanceKeepsAcceptingIt` shows what an instance without the mesh does; `ClusterMeshTest` and `RemoteViewOnAnotherInstanceTest` what the notices do.
