# 0192. A download under a context is served, and an image has no charset

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0189](0189-an-unknown-path-inside-a-context-goes-to-its-page.md) (the single-page fallback leaves every path under `/dispatcher/` alone) and [0188](0188-the-image-route-is-the-image-controller.md) (the image is `image/png`, with no charset). Amended by [0196](0196-each-deployed-context-is-served-by-the-static-files-and-the-root-lists-them.md) (the deployed files are the static files', not a route's; what this record decides stands).

## Context

Two answers of the full backend were not what its routes meant, and the reference implementation of this design answers them the same way:

- The single-page fallback let only a root `/dispatcher` through. A remote page's download under its context, `GET /<context>/dispatcher/<route>/download/<n>`, which `DownloadController` serves, was redirected (302) to `/<context>/index.html`, so a page served under a context could not download what its session offered.
- The server's default content type is JSON (`config.http.defaultContentType`), and the web server adds its charset to the type a route sets: the product image was served as `image/png;charset=utf-8`. The route's own test runs on a server without that default, and did not see it.

## Decision

- **The fallback does not redirect a path that contains `/dispatcher/`,** at the root or under a context, besides the paths it already left alone (`startsWith("/dispatcher")` stays). The download route answers it: the file, or its own refusal.
- **`ImageController` answers `image/png` with no charset:** it clears the response's character encoding after it sets the type, as `JavalinApiRoutes` does for an answer that is not JSON.

## Consequences

- `RouteOrderTest.aDownloadUnderAContext_isTheRemoteHostsToAnswer_notItsPages` asks for a download under a context with an address no session signed and gets the download route's 404, not a redirect.
- `ProductImageEndpointTest.thePicture_isImagePng_withNoCharset` asks the whole backend for an image, original and scaled, and gets `Content-Type: image/png` exactly.
- Both fail without their change.
