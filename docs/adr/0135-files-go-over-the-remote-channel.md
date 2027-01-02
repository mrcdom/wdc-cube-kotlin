# 0135. Files go over the remote channel

- **Date:** 2026-12-26
- **Status:** Accepted. Amended by [0136](0136-the-client-is-one-host-and-the-framework-makes-the-remote-sessions.md): a remote application installs its support's client host (`useHost(remote.clientHost())`), which takes the reads, instead of overriding `requestClientFile`.

## Context

A presenter could not take a file from the user (an image, an attachment, an import) or hand one to them (an export, a stored document). The remote channel carried only form values and scopes. A view that needed a file had to call a route of its own, outside the session, its authority and its turn.

Two things decide the design:

- **The presenter decides, not the client.** What the client says of a file (its name, size and type) is a claim. The presenter must be able to refuse a file before reading it, and to read no more than it accepts. The server judges the bytes it reads.
- **One connection, one session.** A route of its own would need its own authority (a ticket, a cookie) and its own routing to the instance that holds the session. The connection already proves who the client is, and already reaches that instance.

## Decision

**Upload: the event tells what the file is, and the presenter asks for its bytes.**

- A scope declares the files an event carries: `FormParam.files(name)` or `FormParam.file(name)`. The presenter gets each as a `ChosenFile(id, name, size, type)`: the id is the client's, and the rest is the client's claim.
- The presenter reads a file with `app.clientFile(file, limit)`, or its first bytes with `app.clientFileHead(file, n)`. Each answers a `suspend () -> ByteArray`, which a `Delivery` waits on off the turn of the actions; called in a turn, it fails.
- A read fails with a `ClientFileException`, whose reason is `TOO_LARGE`, `UNREADABLE`, `GONE` or `UNSUPPORTED` (kept for a host that cannot read files; none throws it yet). A file whose claimed size is over the limit is refused before any byte is asked for. A client that sends more than the limit fails the read as `TOO_LARGE`; a head read is cut at its limit.
- A remote application hands its reads to its host: it overrides `CubeApplication.requestClientFile` with its support's (`remote.requestClientFile`). By default the application reads the files a local view kept, and a read of any other fails as `GONE`.
- **On the wire:**
  - the host's message carries `"fileRequests": [{"request", "id", "limit", "head"?}]`;
  - the client answers in binary WebSocket frames on the same connection: four bytes (big-endian) with the length of a JSON header, the header, then the bytes;
  - the header is `{"request", "last"}` for a piece and `{"request", "failed"}` for a refusal (`tooLarge`, `unreadable` or `gone`);
  - a piece is at most 32 KiB (`FILE_PIECE`);
  - the client answers at once, also while it holds a pending message;
  - a frame that does not parse, whose `last` is no boolean, or that answers no request, is dropped;
  - a read fails as `GONE` after 30 seconds with nothing from its client, counted from the request (a message held back counts too); a frame for any read counts, since the client sends its files one after another.
- A client forgets a file once it sent it whole. A local view keeps the file in the application itself, with `app.keepClientFile(name, type, size, content)`, and sends the `ChosenFile` that answers in its event.

**Download: the presenter offers a file, and the host gives it a short-lived signed address.**

- `Download.of(name, type, bytes)` holds a file the presenter builds. `Download.of(name, type, content)` holds a stored one, read only when it is fetched. `.inline()` makes it open in place of being saved.
- A plain `prop<Download?>` (or a list of them) is a link the user follows. A `downloadProp()` is a file to save at once: it empties once its file was fetched (`Download.fetched()`, in a turn of the actions), so it is never saved twice, also after a reconnection. The remote host empties it once it wrote the file whole to the socket; a transfer that fails while it writes leaves it offered. `fetched()` is for a host that serves the file at an address: a local view never calls it, but takes the file while drawing, with `setSilently(null)`, as the framework allows for a one-time notice; it empties the field only while it still holds the download it read, so one the presenter offers meanwhile is saved at the next drawing. Calling `fetched()` once saved would leave the field full meanwhile, and each view would have to remember which download it already started, or a redraw would save it twice. A download taken from a view that goes away before its save ends (the receipt left, an Android configuration change while the creator is open) is not saved, as with any notice the view took.
- **The remote host:**
  - writes a download as `{"name", "type", "url", "inline"?}`;
  - the url is relative to the session's dispatcher address: `download/<id>?exp=<s>&sig=<hmac>`;
  - the signature is the host's, for the purpose `download`, over the session id, the download id and the expiry. Another session, a changed id or expiry, or a bad signature finds nothing (404);
  - an address lives one hour, and a session offers at most 100: past that, the oldest is forgotten, also when a scope still shows it;
  - the answer has `Content-Disposition: attachment` (or `inline`, with the name in ASCII and in UTF-8), `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox; default-src 'none'` and the host's no-cache headers.
- **Routing:** the address sits under `/dispatcher/<sessionId>/`, so the routing that sends a session's socket to its instance sends its downloads there too. The Docker's nginx takes the session id from both paths. Since the path carries the session id, which lets whoever has it take the session, neither nginx nor the Store's backend logs it.

**The bridges and the view contract.** Both browser bridges send the files a view chose (`bridge.chooseFiles`), answer the host's requests, report how far each file went (`onFileProgress`), and turn a download into an address (`downloadUrl`) or save it once (`saveDownload`). The view contract types an upload by each client's file: `File` in TypeScript and `Blob` in Kotlin/JS. A download is a structure of its own, with its fields documented.

**Local views.** Each turns a file the user picks into `keepClientFile`, and a download it took while drawing into what the platform saves:

| View | Picks with | Saves with |
|---|---|---|
| Compose desktop | the system's file dialog | the system's save dialog |
| Compose web, native web | an `<input type="file">` | a Blob link, downloaded |
| Compose Android, native Android | the system's document picker | the system's document creator |
| Compose iOS, native iOS | the document picker | the document picker, exporting |

**The Store:**

- an administrator or a manager replaces a product's image: `ProductImageUpdate` (`PUT /products/{productId}/image`, roles ADMIN or MANAGER), judged by its bytes (the first four of a PNG or the first three of a JPEG, at most 2 MB). The presenter refuses a file by its claimed size and type before reading it, and reports its steps (reading, saving) as the load's progress ([ADR 0131](0131-a-load-reports-how-far-it-got.md)). The image keeps its address, so the scope counts the replacements (`ProductScope.imageVersion`), and a view fetches the image again with it in a `?v=` of its own, which the image route ignores. The steps do not tell it: a fast replacement shows and clears them within one message;
- a receipt can be downloaded as a text file in the user's language;
- a REST client carries the image in Base64, a third larger. The REST API takes a body as large as the largest image needs (`StoreApiRoutes.MAX_REQUEST_SIZE`), and the Docker's nginx as much (`client_max_body_size 3m`). Javalin's and nginx's 1 MB would refuse any image over about 750 KB with a 413.

## Consequences

- A presenter refuses a file by what the client says, before any byte travels. It reads at most what it accepts, and its answer comes in a turn of its own.
- Files share the connection's proof and its instance: there is no new route that needs authority or routing of its own.
- A file being read blocks no turn of the actions. A read whose connection drops fails as `GONE`, and the presenter's failure handler gets it.
- A REST body may now be close to 3 MB, on every route that reads one (the limit is the web server's). What an action reads stays checked by its own codec and rules.
- A download's address names the session: the browser keeps it in its download history. It is good for an hour and for that session only, but while the session lives it is as sensitive as the session id the page keeps.
- A local view reads a file whole before the read checks its size: the claimed size, which a platform may not know (Android and iOS then say 0), is what keeps a large file from being read.
- The content of a built download stays in the session until it is forgotten: an expired address is dropped when the session writes its next download, or when it is evicted.
- Local views save an `.inline()` download like any other.
- Conformance fixtures `host/13-client-files.json`, `host/14-downloads.json` and `client/27-client-files.json`, run by both bridges and by the host, in process and over the socket.
