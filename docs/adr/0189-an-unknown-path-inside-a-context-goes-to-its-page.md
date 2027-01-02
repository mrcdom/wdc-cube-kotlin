# 0189. An unknown path inside a context goes to its page

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0187](0187-the-remote-host-is-a-module-and-finds-its-contexts.md) (there is no fallback to the landing page left). Amended by [0192](0192-a-download-under-a-context-is-served-and-an-image-has-no-charset.md): a path that contains `/dispatcher/`, a download under a context, is not redirected. A deployed file is served by the static files: [0196](0196-each-deployed-context-is-served-by-the-static-files-and-the-root-lists-them.md). Amended by [0204](0204-a-deployed-file-is-served-whatever-its-extension.md): a file a context holds is served whatever its extension.

## Context

The server's last filter sent every path no route had, outside the API, the health checks, `/metrics`, the socket and the deployed contexts, back to the landing page (`/`). A path inside a deployed context that is no file of it, such as an address a single-page client keeps in its history, was answered 404 by the context's files. It was the wrong way around: the client that knows such an address is the context's page, and the landing page hid a mistyped address at the root.

## Decision

- **The last filter is the single-page fallback.** A path with a second segment (`/<context>/anything`) that is not under `/api/` (at the root or under a context), `/ws/`, `/health`, `/dispatcher` (and, since [0192](0192-a-download-under-a-context-is-served-and-an-image-has-no-charset.md), any path that contains `/dispatcher/`), `/web-cache/` or `/__dev/`, and not a static resource by its extension, is redirected (302) to `/<context>/index.html`. It is logged at debug: "SPA fallback for path: … -> …/index.html".
- **An unknown path at the root is not redirected:** it is answered 404. `/`, `/metrics` and `/cluster` have no second segment and are not touched.
- The deployed contexts' files are still served by the server's own routes, with `.gz` and the guard that keeps a request inside its context's folder.

## Consequences

- A client deployed under a context can be opened at any address it keeps; a missing file with a known extension is still 404.
- `RouteOrderTest` checks both: a path inside a context goes to its page, and one at the root is 404.
