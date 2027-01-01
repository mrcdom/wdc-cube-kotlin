# 0197. The task routes, the session events and the CORS settings in the reference form

- **Date:** 2027-01-01
- **Status:** Accepted. Amends [0174](0174-the-framework-serves-the-actions-and-no-rest-toolkit.md) (the tasks have no routes of their own), [0195](0195-without-the-mesh-the-instances-tell-each-other-nothing.md) (`SessionEvents.NONE`), [0193](0193-cors-takes-its-settings-and-answers-the-preflight-first.md) (`CorsSettings` and `Cors.refusalOf`) and corrects [0196](0196-each-deployed-context-is-served-by-the-static-files-and-the-root-lists-them.md) (the order of the contexts).

## Context

Four small forms still differed from the reference implementation of this design, with nothing in this platform that asks for them:

- `JavalinApiRoutes.configure` registered `GET` and `DELETE` at `<base>/tasks/{task}` when the dispatcher follows tasks, though the route it registers after the actions' for every other path under the base (`<base>/<rest>`) already hands those requests to the dispatcher, which answers the tasks.
- The session events that tell no one were `SessionEvents.LOCAL`; the reference names them `NONE`.
- `CorsSettings` kept the list of hosts it was given, which its caller could still change; `Cors.refusalOf` took no `null`.
- The backend registered the deployed contexts in the order of their names; the reference registers them as the folder lists them, and only its landing page sorts them.

## Decision

- **The tasks' requests go through the fallback route.** `JavalinApiRoutes.configure` registers one route per action and then the fallback, for every method the API takes; the dispatcher follows a task at `/tasks/{task}` or refuses the path. The document lists the tasks' route whenever an action reports how far it got (`OpenApiWriter.document`), so `ApiDispatcher.followsTasks`, `OpenApiWriter.tasks` and the `tasks` of `StoreApiRoutes.openApi` and `StoreApiDocs.writer` are gone.
- **`SessionEvents.LOCAL` is `SessionEvents.NONE`:** "tells no one: right for one instance. The backend's mesh between instances (with `cluster.peers`) tells the instances it connects." It is the default of `AuthSettings.events`, and what `StoreRepositoryBootstrap` uses without the mesh.
- **`CorsSettings` holds a copy of `allowedHosts`** (`toList()`, as the reference's `List.copyOf`). It is a class equal by its parts, as the reference's record is, no longer a data class: there is no `copy` or `componentN`. **`Cors.refusalOf(entry: String?)`** refuses `null` as an entry that is no origin ("Not a valid origin: 'null' (scheme://host[:port], or a host for https)").
- **The deployed contexts are registered in the order the folder lists them;** the landing page sorts its cards.

## Consequences

- Breaking for 0.6.0 (unpublished): `SessionEvents.LOCAL` is gone; `CorsSettings` has no `copy` or `componentN`.
- The tasks' tests (`ActionTasksTest`) run through the fallback route.
