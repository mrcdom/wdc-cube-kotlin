# 0191. A web cache keeps what the pages load from a CDN

- **Date:** 2026-12-31
- **Status:** Accepted.

## Context

A page may load scripts, styles and fonts from a CDN. Each load then depends on that CDN, and the browser talks to another origin. Served through the backend, fetched once and kept on disk, they work offline after the first load and come from one origin; the backend had no such route.

## Decision

- **`WebCacheController`** (package `br.com.wdc.store.backend.controller`) answers every `GET /web-cache/<host>/<path>`, registered by `BackendServer` right after the products' images, as a before-handler that skips the rest. The first request fetches `https://<host>/<path>` (with its query) and keeps it under `data/web-cache/<host>/<path>`; a path with no known extension is kept as `_index.js` inside a folder, and a query adds the hash of its text to the file's name. Later requests are served from disk.
- **Only listed hosts:** `server.webCache.hosts`, by default `cdn.jsdelivr.net`, `fonts.googleapis.com`, `fonts.gstatic.com` and `jspm.dev` (`DEFAULT_HOSTS`). Another host, and a path with a `.` or `..` segment (plain or percent-encoded), are `404` and fetch nothing. A redirect is followed only to a listed host over https, at most 5 times (`MAX_REDIRECTS`); otherwise the answer is `502` and nothing is kept.
- **What it answers:** the content type by the extension; scripts and styles with `Cache-Control: public, max-age=86400`, their `https://` addresses rewritten to `/web-cache/` (and, from `jspm.dev`, the `/npm:` imports too); anything else with `public, max-age=31536000, immutable`.
- **How it fetches:** one request at a time, no redirect followed by the client, a 15 s connect timeout and a 30 s request timeout, `User-Agent: Mozilla/5.0 (compatible; WDC-WebCache/1.0)`. The fetcher is internal and replaced in `WebCacheControllerTest`.
- The single-page fallback leaves `/web-cache/` alone.

## Consequences

- The backend reaches out only to the hosts it lists: an address of the internal network cannot be fetched through it.
- What it keeps is never refreshed: a new version of a file is a new address on the CDN, or the folder is emptied by hand.
