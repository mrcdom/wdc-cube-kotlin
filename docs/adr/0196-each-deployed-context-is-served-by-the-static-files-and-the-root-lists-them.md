# 0196. Each deployed context is served by the static files, and the root lists them

- **Date:** 2027-01-01
- **Status:** Accepted. Amends [0187](0187-the-remote-host-is-a-module-and-finds-its-contexts.md) (the TypeScript client is a remote context too, `remote.react.typescript`), [0189](0189-an-unknown-path-inside-a-context-goes-to-its-page.md) and [0192](0192-a-download-under-a-context-is-served-and-an-image-has-no-charset.md) (a deployed file is the static files', not a route's), and [0020](0020-design-tokens.md) (the landing page lists the contexts; it keeps the tokens' roles). Corrected by [0197](0197-the-task-routes-the-session-events-and-the-cors-settings-in-the-reference-form.md): the contexts are registered in the order the folder lists them; only the landing page sorts them.

## Context

The backend served the web clients in two ways. The TypeScript remote client was built into the remote host's resources and served from the classpath at the root (`/index.html`), or from a folder `STORE_STATIC_FILES_DIR` named. Each folder of the work directory's `deployment/` was served by a route of its own (`/<context>/<path>`), which read the file, chose its type from a table in code and sent the gzipped copy a deploy wrote beside it. The landing page at `/` was a fixed page: a card per client the code knew, a link when deployed, the command that deploys it when not, and the demo users.

The reference implementation of this design serves every client the same way: each folder of `deployment/` is a context of the web server's static files, its remote client is one of them, and the root lists what is deployed, each context describing itself.

## Decision

- **Each folder of `deployment/` is a context of Javalin's static files** (`config.staticFiles.add`: the folder, `Location.EXTERNAL`, `hostedPath = /<folder>`, `precompressMaxSize = 0`), in the order the folder lists them, logged as "Serving frontend context '…' from: … (with API at /…/api/)"; with no `deployment/`, "Deployment directory not found: … — skipping external static files". `/<context>` answers its `index.html` (200), and `/<context>/` is redirected to it (302, `Location: /<context>/index.html`) by the single-page fallback, which runs before the static files. The route per context, its table of types and `deployedFile` are gone.
- **`.wasm` and `.mjs` have their types, with no charset:** the servlet context maps them (`application/wasm`, `application/javascript`), and `BinaryContentTypeFilter` takes away the charset the web server adds to those types.
- **A gzipped copy goes as it is** (kept here, beside the reference's form): a `before` filter of each context answers a `GET` or `HEAD` of a file whose `<file>.gz` the deploy wrote, for a client whose `Accept-Encoding` takes gzip, with the file's type, `Content-Encoding: gzip` and `Vary: Accept-Encoding`, and skips the rest of the handlers. This backend's deploy scripts write those copies. The answer is not timed: the `Server-Timing` handler runs after.
- **The API under each context is registered after the remote host's routes,** as before: the remote host's session id route is under each remote context's `/api`, and the API answers every path under its base that no action has.
- **The TypeScript client is the context `remote.react.typescript`:** its Vite build writes into `deployment/remote.react.typescript` (emptied first) with what its `public/` holds; the remote host finds it by the `remote.` prefix, like the Kotlin client. The classpath folder of the client and `STORE_STATIC_FILES_DIR` are gone.
- **The root is the landing page** (`LandingPageController`, at `/` and `/index.html`): a card per folder of `deployment/`, in order, each linking `/<context>/index.html` and showing the fragment the context's `context.html` holds, verbatim (a context with none says so). Its texts are catalog keys of `:store-i18n` (`landing.title`, `landing.intro`, `landing.noContexts`, `landing.listError`, `landing.noDescription`), in the language the first tag of `Accept-Language` names, the default otherwise; a text is escaped as HTML. The page takes its colors, spacing and type from the design tokens (`landing/tokens.css`).
- **Every web client carries its `context.html`,** an English fragment its build copies beside its `index.html` (the Compose, native and Kotlin remote clients' resources; the TypeScript client's `public/`).

## Consequences

- A new client needs no code in the server: a folder of `deployment/` is served and listed, and one named `remote.*` gets the remote host's routes too.
- The static files serve no file reached through a link: the browser tests copy the deployment into their work directory instead of linking it.
- The page no longer lists the clients that are not deployed, with the command that deploys them, nor the demo users.
- `DeployedFilesTest` asks the whole backend for a context at its path and at its `index.html` (200), and with the slash (302 to its `index.html`), a `.wasm` (`application/wasm`, no charset) and a gzipped copy; `LandingPageControllerTest` checks the cards, their order and descriptions, the language and a missing `deployment/`; `RouteOrderTest` keeps the remote page's session id at the root and under a context.
