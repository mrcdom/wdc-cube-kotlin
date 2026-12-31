# 0188. The image route is the `ImageController`

- **Date:** 2026-12-31
- **Status:** Accepted; amended by [0192](0192-a-download-under-a-context-is-served-and-an-image-has-no-charset.md): the image is `image/png`, with no charset. Corrected where the controller lives (`:backend`, package `br.com.wdc.store.backend.controller`, beside the other controllers; the path is `StoreApiDocs.IMAGE_PATH`), and the document's schemas and task texts brought to the reference's. Amends [0047](0047-the-repositories-are-not-served-over-http.md) (the route is `ImageController`) and [0094](0094-the-stores-rest-takes-the-better-form.md) (the images are registered once, for the root and any context, and documented at one key).

## Context

A product's image was served by `ProductImageRoute`, an object of `:store-api-rest` that `StoreApiRoutes.configure` registered at the root and again under each deployed context, with its source fixed (the product repository), private bounds of the size, its own texts and logs, and its document under the key of each context (`/<context>/image/product/{productId}.png`, server `/`). The reference implementation of this design serves it with an `ImageController` registered once, whose image source a test replaces, and documents it at one key with the context as its server.

## Decision

- **`ImageController`** (in `:backend`, package `br.com.wdc.store.backend.controller`, beside the backend's other controllers) serves `GET /image/product/{productId}.png` and `GET /<context>/image/product/{productId}.png`, registered once by the server (`ImageController.configure(config)`), before the deployed contexts' files. The path is `StoreApiDocs.IMAGE_PATH`, of `:store-api-rest`, which the controller reads and the document writes; the document does not depend on the backend. The tests' REST environment serves the actions only. It answers beside the API (`JavalinApiRoutes.beside`: the body read, the security headers and `Server-Timing`), as before.
- **Its source is injectable:** `Images.of(productId, size)` (internal), the product repository's `fetchImage` by default; `configure(config, images)` (internal) takes another, for a test.
- **`MIN_SIZE` (16) and `MAX_SIZE` (1024) are public;** a size outside is brought to the nearest end, one that is no number is 400 "size is not a number", and one given twice is 400 "size is given more than once". The logs are "Reading the image of product N: the data is out of reach" (a warning, 503) and "Reading the image of product N" (an error, 500).
- **The document** has the image at `/image/product/{productId}.png`, whatever the context, with the context (or `/`) as its server; it is public (`security: []`), and its responses are in the order of their statuses (`500` before `503`). The document's `info` carries the license (MIT), and the intro says how the client tells its language and time zone. As the reference's document: a schema lists in `required` the fields marked `@JsonField(required = true)`; a success's `Server-Timing` is described as `action;dur=12.345`; the `task` tag, `GET /tasks/{task}`'s description and the tasks' `401` and `404` texts are the reference's. The Store's own route (`/session/intent-key`) and the tasks' `429` stay.
- `ImageControllerTest` tests the route over HTTP with an image source of its own; `ProductImageScaling` is public, so it can scale as the repository does. `ProductImageEndpointTest` asks the whole backend for the images of products written through its repository. Both are in `:backend`.

## Consequences

- `StoreApiRoutes.configure` registers the actions and the document only.
- A deployed context reaches the images by a relative address, as before.
