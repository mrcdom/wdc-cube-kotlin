# Remote protocol: specification and conformance fixtures

The messages between a remote Cube host (presenters on the server) and its clients (the browser draws scopes and sends events), version **2**, and the fixtures any implementation — a host or a client, in any language — runs to show it speaks it. Where the full description of the protocol is, who runs the fixtures, and how this set is kept are in the last section ([This repository](#this-repository)).

## The protocol, version 2

One WebSocket per page, at `/dispatcher/<session id>`, with the subprotocol `wdc`. Every message is one JSON object.

### Client → host

| Field | When | What |
|---|---|---|
| `requestId` | always | A whole number from `0` to 2^53−1 (the largest every client represents exactly), growing. The handshake carries the last one the client saw answered (`-1` when none). The host runs a request once: a message whose `requestId` is not above the last one it ran (the client sends anew, on a new socket, what it saw no answer to) is not read. A client whose handshake is answered with a `requestId` above every one it made — the host ran, under this session id, requests of another page — numbers its next request after that one. |
| `newPage` | handshake, optional | Whether none of the page's requests went out yet: `true` in every handshake of a page until the host answers one of them, `false` from then on — also while the page has seen no request answered (`-1`). With `true`, the host counts requests from the start (a page that reloads keeps its session, which ran the requests of the page before); with `false` it keeps its count, whatever the `requestId`, and its answer tells the page the last request run. Without the field — a client from before it existed — a handshake with `-1` is a new page, and any other is not. |
| `clientKey` | handshake | The client's ephemeral ECDH P-256 public key, Base64 SubjectPublicKeyInfo. |
| `protocol` | handshake | The version the client speaks: `2`. |
| `path` | handshake | The page's address (its hash). A host that makes the session from the message after it — the client reconnected to a session the host no longer has — goes there, if the address carries the host's signature. |
| `event` | events | A list of `<vsid>:<code>`: the view instance and the code of its action. The same event twice in one message runs once. |
| `storage` | the first message after each handshake, optional | What the client keeps for the application, by scope: `{"session": {…}, "persistent": {…}, "persistent-secure": {…}}`, each an object of keys and values, each value ciphered with the key of the socket it goes on (as a sensitive form value). `session` is the tab's (`sessionStorage`), `persistent` the site's (`localStorage`), `persistent-secure` the site's secure view (ciphered at rest by the client). A scope with nothing kept is left out, and so is the field when nothing is kept. A session being made takes it, from the first message after the handshake that made it; a session the host still has keeps its own copy and answers with what differs from it (a value the client lacks or has otherwise, `null` for one it should not have). A value that does not decipher is left out. Nothing limits how many entries or how long they are, beyond the size of a WebSocket message. Never in the handshake itself. |
| `locale` | the first message after each handshake, and the next one after it changes; optional | The client's language and time zone: `{"language": "pt-BR", "timeZone": "America/Sao_Paulo"}` — a BCP 47 tag, and an IANA zone or an offset (`-03:00`); a value the client does not know is left out, and so is the field when it knows neither. The host gives them to the application before anything else in the message runs; a value told alone changes that one. They are the client's input, for what it is shown (texts in its language, the day "today" is), never for what it may do. Never in the handshake itself. |
| binary frame | when the host asked for a file | The answer to a `fileRequests` entry: four bytes (big-endian) with the length of a JSON header, the header in UTF-8, then the bytes. The header is `{"request": <n>, "last": false}` for a piece, `{"request": <n>, "last": true}` for the last one (it may carry no byte), or `{"request": <n>, "failed": "tooLarge" \| "unreadable" \| "gone"}`. Pieces are 32 KiB. The client answers at once, also while it holds a message, one file after the other, and forgets a file once it sent it whole; with `head` it sends only the first `limit` bytes and keeps the file. Not ciphered: it goes only on the connection the handshake secured. |
| `<vsid>` | form data | An object with what the user typed in that view (`{"p.label": "…"}`), read before the events run. Files the user chose are a list of what the client says of each, `[{"id", "name", "size", "type"}]` (at most 100): the id is the client's, unique in its connection, and the rest is a claim the presenter judges before any byte goes. Sensitive values are ciphered with the key of the socket they go on (AES-256-GCM, a random 12-byte IV in front, Base64): a value sent again on a new socket is ciphered again. |

The **handshake** is the first message on every socket (a reconnection makes a new one). The key is derived from the ECDH secret with HKDF-SHA256, the session id as salt and `wdc-cube-remote/aes-256-gcm/v1` as info. The client sends nothing else on that socket before the host answers the handshake. After the answer, the client sends its first message at once — the requests that waited, or a keep-alive when none did —, with what it keeps (`storage`), so that the host always has it. A session starts with that first message: a host that has no session of the id answers the handshake with its key and version, and makes the session from that message; its first navigation — to the browser view's `p.path` in that message (the browser's start), or else to the handshake's `path` — waits for it, since it may read what the client kept (a sign-in kept from an earlier visit). The answer to a session's first handshake therefore carries only `serverKey` and `protocol` (with `requestId`); the answer to the first message after it brings the address and the screen, even when that message changed nothing. A handshake on a session that already started is answered as before, with the address and every view. A socket that drops is one failed attempt, though a browser may tell it twice (an error, then the close); the client shows it on its own copy of the browser's scope (a field `error`, with the number of the attempt, which the host never sends) and then connects again, and what it saw no answer to goes again once the new handshake is answered — less what that answer says the host already ran. A page sends its requests only after one of its handshakes was answered, which is why it can call itself new until then: a socket that drops before the answer took none of its requests with it. One that drops later, before any request was answered, may have: that page's next handshake carries `-1` and `"newPage": false`, and the host answers with the last request it ran instead of counting from the start and running them again. The field came after version 1 was out, and did not change it: a host that does not know it ignores it, and a client that does not send it gets the rule there was (`-1` is a new page).

The browser's view is `7b32e816a191:0`. Its codes: `-1` start (form `p.path`), `-2` the history changed (form `p.path`), `1` the alert's OK, `2` keep-alive, which runs as it comes, without waiting for an action in progress (its answer waits for it).

### Host → client

| Field | When | What |
|---|---|---|
| `requestId` | always | The last client request run — in a write between answers (a flush, or an action's progress while its events run), the last one answered, below one still running; to a handshake, the higher of that and the handshake's own (`-1` to a new page, whose count starts again): the client drops its queue up to there and sends the rest again. A request that brings an `event`, the first time it comes, is always answered — with its `requestId` alone when nothing changed: the client waits for the answer to what its user did. |
| `serverKey` | answer to a handshake | The host's ECDH P-256 public key, Base64 SubjectPublicKeyInfo. |
| `protocol` | answer to a handshake | The version the host speaks with this client. |
| `uri` | once the host has an address | The address the client shows, signed by the host (it carries a `sign=…` parameter): the current one, in the first message after the host published it again (a navigation, an action, a load's answer), changed or not, in one whose address changed, in the answer to the first message after a session's first handshake, and in the answer to a handshake on a session that already started. The answer to a session's first handshake has none: the session has not started yet. A message that answers nothing the user did (a keep-alive, a push of views alone) leaves it out. The client shows it as the page's hash: the first address of the page, and the answer to a Back or Forward, take the place of the browser's entry (`replaceState`); any other is a new entry (`pushState`), and the address the page is at already adds none — once per step of the user's (each request of the user's; a dropped socket ends the one that ran): the step's first new address makes its entry, and its later ones (an action's progress, then its answer) take the place of that entry. While a Back or Forward waits for its answer, an address in a message that answers an earlier request (the answer to a handshake) changes nothing. |
| `uriReplace` | with `uri`, when the application asked; optional | `true`: the address takes the place of the browser's current entry (`replaceState`) instead of making one — a form that saved and opens the record it made, a dialog closed, a tab switched, a navigation the application redirected. When the address is the entry the current one was made from (kept in `history.state`), the client goes back to it (`history.go(-1)`) instead, and tells the host nothing of that Back. Left out otherwise; a client that does not know it adds the entry, as before. While a Back or Forward waits for its answer, the answer takes the entry's place anyway. |
| `uriReplaceUnder` | with `uriReplace`, when the application named a place; optional | The names of the application's places under the one it named, that one among them: the address also takes the place of the entries just before the current one whose place (the address's text before `?`) is one of them. The client goes back to the entry before them when it is the address, or else to the earliest of them, where it writes the address; it tells the host nothing of either Back. Left out for the current entry alone; a client that does not know it replaces the current entry alone. |
| `pending` | after `uri`, while a load is on its way, and once when the last one is answered | `true` while a load off the turn of the actions (a `Delivery`) that is not complementary is still on its way: more of this screen is coming. `false`, once, in the first message after the last one is answered — with no `scopes` if no view changed. Left out otherwise. A client holds a message that brings `pending: true` and a `uri` (it follows a step of the user's), drawing nothing of it, and the messages after it, until one with no `pending: true` comes, 1 second goes by (`PENDING_HOLD_MS` in the TypeScript bridge), or the socket fails or closes; then it draws them all together, in order. While it holds, the page stays busy (`submitting`). A message without `pending: true`, or without `uri`, is drawn at once. Which loads count is the presenter's to say. |
| `scopes` | when views changed | Only the views that changed: `{"#": "<vsid>", <field>: <value>, …}`. A field `<name>ViewId` holds a child view's vsid; `<name>ViewIds`, a list of them (empty included). A view created while answering goes out in the same answer. A view goes whole the first time, and after that as a patch, `"~": true` after `"#"`, of the fields changed since its previous write: the client merges it — a field present replaces the one before, `null` removes it, an absent one stays —; a field the whole would leave out (null, blank) goes as `null` under the name it would use (`<name>ViewId` for one that held a scope). A scope without `"~"` replaces the one the client had. The host sends a view whole again when the client may have lost or misread what it had: the answer to a handshake on a started session, an answer after one that could not be built or sent, an event to a view the client should no longer have, what the client sent that the view did not take, and a change inside a value no field saw. A view with nothing to patch is not in `scopes`. |
| `storage` | when the application changed what the client keeps | What changed since the last message, by scope (`session`, `persistent`, `persistent-secure`), each value ciphered with the key of the socket it goes on, `null` for a removal. Never in the answer to a handshake, which gives the client the key it needs: the changes go in the next message. What the host sent is taken as given once the message is written; if building or writing it fails, the changes go back, and a change made since wins. The client keeps what it gets, in order: a value is kept, `null` removes the key, a value that does not decipher is refused. |
| `releasedViews` | after `scopes` | The vsids of the views the host let go of since its last message; the client drops each one (at once, or when it leaves the screen). |
| `activeViews` | once, after a handshake on a started session, or of a page that is not new | The vsids of every view the host has, sent in the first answer after the handshake that reached the host (again in a later one if that answer could not be sent). A page that is not new holds views even when the host makes its session anew under the same id (it let the old one go): the answer that starts the new session lists the views it has, after its scopes: a session made anew hands out the ids of the one before. A `releasedViews` the host sent on the socket that dropped may have been lost with it: the client drops every view it has that is not in the list (the browser's view excepted), at once or when it leaves the screen. |
| `fileRequests` | when a presenter reads a file the client offered | `[{"request": <n>, "id": "<the file's>", "limit": <bytes>, "head": true?}]`: the host's number for the read (never repeated in the connection), the file, the most bytes it takes, and `head` for only the first `limit` bytes. A file larger than `limit` is refused; the host cuts a read whose pieces pass it, fails one whose socket drops before its last piece, and drops a frame of a request it did not make or that already ended. |
| a download, in a scope | when a scope's field holds a file the presenter offers | `{"name", "type", "url", "inline": true?}`: `url` is relative to the session's dispatcher address (`<ctx>/dispatcher/<appId>/`), `download/<id>?exp=<s>&sig=<signature>`, signed for this session and good for an hour; `inline` to open the file rather than save it. A field that holds a file to save at once is emptied (`null`) once its file is fetched, so a client that draws it again never saves it twice. Fetching an address the session did not sign, or that expired, is `404`. |
| `error`, `protocols` | refusal | `"unsupported-protocol"`, and the versions the host speaks. |

A vsid is `<vid>:<instance>`: the vid names the client component that draws that kind of scope (12 hex digits, declared by the scope class), the instance numbers the view in the session.

The browser's alert `{"id": -1, …}` says two things by who made it: from the host, the unexpected error, its one argument the cause's message, when there is one (the client words the alert in its user's language; what failed stays in the host's log); made by the client itself, when it stops (out of date, taken over, the session unknown again), the whole text in its one argument. A client tells them apart by whether it has stopped.

### What a client gets wrong

None of it is a failure of the host, or anything the user did: the host writes a line in its log, shows no alert, and the session goes on.

- **A message that is not one of the protocol's is discarded**, unread and unanswered: one that is no JSON object; one with no `requestId`, or with one that is no whole number in its range (`1e20` rounded to the largest id there is would make every later request look like a repeat; `-1` belongs to a handshake — a message with a `clientKey` — only); an `event` that is no list of strings; a `newPage` that is no boolean; a `clientKey` that is no string. A `protocol` that is no number is a version the host does not speak, and is answered as one.
- **An event the host cannot take is skipped**: a code that is no number, form data that is no object, a code no action of the view is bound to, a form value that does not convert to what the action reads, a ciphered value that does not decipher. For the last three the view is sent again as it is, so the client shows what the host has.
- **A client that goes away** — its socket closes, fails under the host's answer, or times out — is no error either. What the host sent to a socket that was going away may never have arrived, so **the answer to every handshake on a session that already started carries every view** the session shows, changed or not (a session's first handshake is answered with no view: the answer to the first message after it brings them).
- **A connection is the session's from its handshake.** A message on a connection that has not sent one is answered with `unsupported-protocol`, and the host closes the socket with **4002** — and makes no session, when the host has none of that id; one on a connection another replaced is not read. A handshake with a version the host does not speak, or none, is answered and closed the same way. A handshake whose `clientKey` the host cannot read is not answered: the host forgets the key of the connection before (nothing more is ciphered with it) and closes the socket with **4001**, as for an id it does not accept.
- **The message a session is made from** — the first after its handshake, which brings what the client keeps — goes where its address says (`p.path`), and no further: what the user typed and the events in it (the page's start, `-1`, among them) were aimed at the session the page asked for, which that navigation made. It is answered as a request carried out. A request the page sent while its socket was down, to a session the host has since lost, is so answered and not run.

### The session

The session id travels in the socket's path (`/dispatcher/<id>`). A tab that holds none asks the host for its own (`GET /api/session/init`, `{"appId": …}`), and keeps it in the tab, so that a reload finds the same session; two tabs that load at once get one each. A host that does not accept the id — it did not make it, or its signing key changed — closes the socket with code **4001**. The client then forgets the id it kept and reloads, to ask the host for another; if that one is refused too, before the host answered a handshake, the client stops and tells the user the page is out of date (the same alert as for the version), instead of reloading forever.

A host may keep a limit to its sessions alive at once. At it, the request for an id answers `503 {"error":"capacity_exceeded"}`, and a socket that would make a session — its first message after the handshake, under an id the host has no session of — is closed with code **4003**, after the handshake's answer and with no answer to that message. Neither is the page's fault: it asks for an id again, and connects again, later, as after any drop (waiting longer each time).

A session has one connection. A new socket of the same id takes the session over, and the host closes the one it replaces with code **4004** — to a page that reconnected, a socket it had already given up; to another page with the same id (a browser that duplicates a tab copies what the tab kept), the news that it lost the session. That page sends nothing more, does not reconnect and does not reload (which would take the session back, and so on), and tells the user (the browser's alert, `{"id": -1, "args": ["This page was opened in another tab or window. Reload it to continue here."]}`; an application may supply its own text).

### A secure connection

Browsers give Web Crypto only to secure pages (HTTPS, or `localhost`). Without it — a page on plain HTTP — the client makes its key with a pure JavaScript cryptography of the same parameters (P-256, HKDF-SHA256, AES-256-GCM), and the session works as on HTTPS: the host cannot tell the two apart. Over plain HTTP that keeps the values from whoever only listens on the network; it does not keep them from whoever can change the traffic, who can change the page's script itself, and nothing authenticates the host's key: TLS does.

### The version

The host answers a handshake with a version it does not speak — or with none — and any message before an accepted handshake with `{"requestId": …, "error": "unsupported-protocol", "protocols": [2]}`, reads nothing in it, and closes the socket with `4002`. The client then sends nothing more, does not reconnect, and tells the user the page is out of date (the browser's alert, `{"id": -1, "args": ["This page is out of date. Reload it to continue."]}`; its OK reloads the page). That text is the client's default: an application may supply its own (translated); the fixtures check the default. The version goes up only when the wire changes in a way the other side cannot read: version 2 came with the patches, which a version 1 client would take for whole scopes and lose the fields they leave out.

## The fixtures

`host/*.json` are for hosts: messages to send, and the answers to expect. `client/*.json` are for clients: messages to receive, what the user does, and what to expect. Each file is `{"description": "…", "steps": [ … ]}`, run in order, on a new session (a client fixture, on a new tab).

| Host fixture | What it shows |
|---|---|
| `host/01-handshake.json` | The handshake's answer: the host's key and version, and no address or scopes; the first message after it (with an empty `storage`) is answered with the first scopes and a signed address, though it changed nothing |
| `host/02-unsupported-protocol.json` | Another version, none, or a message before an accepted handshake: refused, and not read |
| `host/03-events-and-scopes.json` | Form data and events; only the views that changed; a new view in the same answer; `releasedViews`; an event answered even when nothing changed |
| `host/04-repeated-request.json` | A request runs once; what a handshake is answered with; every view again after a handshake |
| `host/05-what-a-client-gets-wrong.json` | Messages out of the protocol's shape discarded, events the host cannot take skipped |
| `host/06-new-page.json` | `newPage`: a page that reconnects before any answer, and one that is new |
| `host/07-scope-patch.json` | Whole the first time, then a patch of the fields changed; the views of the fields left out stay; a handshake on a started session sends every view whole |
| `host/08-invalid-client-key.json` | A handshake whose `clientKey` is no P-256 key: no answer, and the socket closed with 4001 |
| `host/09-active-views.json` | `activeViews`: once in the answer to a handshake on a started session, absent from the answers after it; not to a new page |
| `host/10-active-views-of-a-session-made-anew.json` | `activeViews` to a page that is not new, whose session the host made anew: in the answer that starts it, after its scopes |
| `host/11-locale.json` | `locale`: the application has the client's language and time zone from the first message after the handshake; a later one changes them, a value told alone changes that one |
| `host/12-history-replace.json` | `uriReplace`: a navigation the application marks to replace the entry sends it with its address, a redirect inside that navigation keeps it, and the next address goes without it |
| `host/13-client-files.json` | Files: the event tells what the user chose, the host asks for the reads in `fileRequests` and the client answers in binary frames; a file larger than the limit is refused without asking, one that turns out larger fails when its pieces pass the limit, a client that cannot read it says so, and a frame of a request never made is dropped |
| `host/14-downloads.json` | A download field goes out as `{"name", "type", "url"}`; fetching the address gives the file and empties the field; an address the session did not sign is not found |
| `host/15-history-replace-up-to.json` | `uriReplaceUnder`: a navigation that replaces up to a place sends the names of the places under it, sorted; a replace of the current entry alone and a new entry send none |

| Client fixture | What it shows |
|---|---|
| `client/01-handshake.json` | The handshake goes first, alone; then the requests that waited |
| `client/02-events-and-released-views.json` | What the user typed goes with the event; scopes replaced; a released view dropped |
| `client/03-unsupported-protocol.json` | A host of another version: the client stops and says the page is out of date |
| `client/04-session-invalid.json` | Close code 4001: forget the id and reload; refused again, stop |
| `client/05-plain-http.json` | No Web Crypto (a page on plain HTTP): the session is secured all the same, with the pure JavaScript cryptography — the handshake carries the client's key, and what the page keeps goes and comes ciphered |
| `client/06-session-taken-over.json` | Close code 4004: the client stops, and does not reconnect or reload |
| `client/07-reconnection.json` | A socket that drops: one failed attempt, a new handshake, the unanswered requests again |
| `client/08-answer-ahead-of-the-page.json` | A handshake answered with a request the page has not made: the next one is numbered after it |
| `client/09-drop-before-any-answer.json` | A drop before any answer: the next handshake says the page is not new, and the host's word is taken |
| `client/10-pending-navigation.json` | A navigation answered with `pending: true`: the old screen stays until `pending: false` comes, and both are drawn together; a pending answer on the same screen is held too; an answer without `pending` is drawn at once, also one that only changes the address's parameters |
| `client/11-storage.json` | What the page keeps goes, ciphered, in the first message after each handshake — the requests that waited, or a keep-alive when none did — and never in the handshake; what the host changes is kept: a value is kept, `null` removes the key; a scope with nothing kept is left out |
| `client/12-session-not-made.json` | Close code 1011 after the handshake: no reload, a reconnection with the same id; the handshake's answer does not start the count again |
| `client/13-scope-patch.json` | A scope with `"~": true` is merged field by field (present replaces, `null` removes, absent stays); one without replaces the whole |
| `client/14-history.json` | The first address takes the place of the browser's entry, later ones are new entries, the address the page is at adds none, and the answer to a Back takes the place of the entry the browser went to |
| `client/15-back-across-a-drop.json` | A Back while the socket is down: the address of the handshake's answer, from before the Back's own, changes nothing; the answer to the Back takes the place of the entry |
| `client/16-active-views.json` | `activeViews` after a reconnection: a view the host no longer lists is dropped, the others stay |
| `client/17-capacity-exceeded.json` | Close code 4003: no reload, a reconnection with the same id, later |
| `client/18-active-views-of-a-session-made-anew.json` | `activeViews` in the answer that starts a session made anew: a view under an id it hands out again stays, the others go |
| `client/19-progress-address.json` | An address that comes while a step of the user's runs (its progress) makes the step's entry, and the step's later addresses, its answer's included, take its place: one entry per step |
| `client/20-progress-address-across-a-drop-and-two-steps.json` | A socket that drops ends the step that ran: the next step's address is a new entry; two clicks before an answer are two steps, two entries |
| `client/21-a-first-message-that-answers-no-handshake.json` | A first message on the socket with no host key: the client closes the socket, sends nothing on it, and connects again |
| `client/22-a-released-view-on-screen.json` | `releasedViews` for a view on screen: it stays until it leaves the screen, and is dropped then, at once |
| `client/23-a-view-off-screen-the-host-keeps.json` | A view that leaves the screen without being released stays, and a later patch to it finds it |
| `client/24-a-key-pair-the-browser-cannot-make.json` | A browser that cannot make the connection's key pair: the client stops, sends no handshake and says the page needs a secure connection |
| `client/25-locale.json` | `locale` goes in the first message after each handshake, never in the handshake, and again in the next message after it changes; not in between |
| `client/26-history-replace.json` | `uriReplace` takes the place of the current entry; an address equal to the entry before goes back to it, and the host is told nothing of that Back |
| `client/27-client-files.json` | The files the user chose go as what they are in the event's form data; asked for, the page answers in binary frames at once, also while it holds the message that asks: all of the file, with `head` its first bytes, `tooLarge` for one larger than the limit (still kept), `gone` for one it no longer has |
| `client/28-history-replace-up-to.json` | `uriReplaceUnder` takes the place of the record's entries too: back to the entry before them when it is the address, else to the earliest of them, which gets the address; the host is told nothing of either Back |

### Host steps

| Step | What the runner does |
|---|---|
| `{"send": {…}, "expect": {…}}` | Sends the message; the next answer must match `expect`. |
| `{"send": {…}, "expectNothing": true}` | Sends the message; no answer may come. |
| `{"sendBinary": {"header": {…}, "base64": "…"}, …}` | Sends a binary frame made of that header and those bytes, then `expect` or `expectNothing` as above. |
| `"expectPushed": {…}` | Added to any step: after it, the host writes a message on its own (a background flush: a read's or a fetch's answer) that must match. |
| `{"fetch": "<url>", "expectFetched": {"status", "type"?, "base64"?}}` | Fetches the address over HTTP, relative to the session's dispatcher address; the answer must have that status, and that content type and those bytes when given. |
| `"expectClosed": <code>` | Added to either step above: the host closes the socket, with that code, as it handles the message. |

Host fixtures run against the **conformance application**, which each host implements:

- Its root scope (the browser's content) has vid `c0ffee000001`, a field `count` (a number, `0` at first), a list `rows` of row scopes (`rowsViewIds`, empty at first) and a field `locale` (absent at first). Event `1` adds one to `count`; event `2` adds a row whose `label` is the form value `p.label`; event `3` sets `locale` to the language and the time zone the client told, `"<language> <timeZone>"`. Its field `tab` (absent at first) is the place's parameter `ct-tab`: event `4` opens the tab in the form value `p.tab` as a new entry, event `5` opens it replacing the entry (`flipReplacing`), and the tab `moved` redirects to the tab `there`. Event `6` reads the files of the form value `p.files`, of at most 8 bytes each, and event `7` the first 2 bytes of the one in it; what they read goes in its field `files`, joined by commas: `"<name>=<content>"`, `"<name>^<head>"` or `"<name>:<reason>"` (`TOO_LARGE`, `UNREADABLE`, `GONE`). Event `8` offers `hello.txt` (`text/plain`, `hello`) in its field `download`, a file to save at once. Event `9` opens the tab in `p.tab` in the place of the entries under the place `record` (`flipReplacing(upTo)`). Beside its root place, the application lists `record`, a child of the root, its child `dialog`, and `other`, a child of the root beside `record`; no event goes to them.
- A row scope has vid `c0ffee000002`, a field `label`, and event `1`, which removes the row.

### Client steps

| Step | What the runner does |
|---|---|
| `{"start": {"hash": "…"}}` | Starts the client on a page with that hash; its socket (a fake one, in the runner) opens. A second `start` in the same fixture is a reload of the page: the tab's storage stays. With `"noWebCrypto": true`, the page has no Web Crypto (`crypto.subtle`), as on plain HTTP. With `"keyPairFails": true`, making the key pair of the connection fails, whatever the cryptography. With `"kept": {"<scope>": {"<key>": "<value>"}}`, the page already keeps those values for the application when it starts (scopes `session`, `persistent`, `persistent-secure`). With `"locale": {"language", "timeZone"}`, those are the browser's language and time zone; without it the client knows neither, and tells none. |
| `{"setLocale": {"language", "timeZone"}}` | The browser's language and time zone change to those. |
| `{"expectSent": {…}}` | The next message the client sends must match. The browser's keep-alives are left out: the runner removes the event `7b32e816a191:0:2` from every message (a client may send it at any time, alone or merged with other requests), and skips a message left with nothing but its `requestId`. For the same reason a client fixture captures request ids instead of naming them. |
| `{"expectSent": {"binary": {"header": {…}, "base64": "…"}}}` | The next thing the client sends must be a binary frame with that header and those bytes. |
| `{"expectNothingSent": true}` | The client sends nothing (other than keep-alives) for a while. |
| `{"receive": {…}}` | The host's message arrives. |
| `{"setField": {"vsid", "name", "value"}}` | The user typed in a view's form. |
| `{"chooseFiles": {"vsid", "name", "files": [{"name", "type", "base64"}]}}` | The user chose those files in a view's form field. |
| `{"fire": {"vsid", "event"}}` | The user fired a view's event. |
| `{"expectScope": {"vsid", "scope": {…}}}` | The client's scope of that view must match. |
| `{"mount": "<vsid>"}` | The view of that vsid enters the screen (its technology mounts it). |
| `{"unmount": "<vsid>"}` | The view of that vsid leaves the screen (its technology unmounts it). |
| `{"expectNoView": "<vsid>"}` | The client has no view of that vsid (it was dropped). |
| `{"expectOutdated": true}` | The client stopped: the host refused its version, the browser can't secure the session, or another connection took the session over. |
| `{"closeSocket": <code>}` | The socket closes with that code (the host's, or `1006` for a connection that dropped). |
| `{"socketError": true}` | The browser tells an error on the socket (before the close that follows a drop). |
| `{"expectNoReconnect": true}` | The client opens no new socket for longer than its first wait before a reconnection (the runner waits 3 s). |
| `{"expectReconnect": true}` | The client opens a new socket (the runner waits a few seconds for it); the steps that follow are about that one. |
| `{"expectKept": {"<scope>": {…}}}` | What the page keeps for the application in each named scope (`session`, `persistent`, `persistent-secure`) must match, values in clear (the runner waits a moment for the client to keep what it got). |
| `{"expectAddress": {"hash": "…", "entries": <n>}}` | The page's address (its hash, without `#`) must be that one, and the browser's history must have `n` entries more than when the page started. With `"at": <i>`, the tab must be `i` entries after the one it was at when the page started. |
| `{"back": true}` | The user goes Back in the browser (the runner waits for the address to change). |
| `{"expectReload": true}` | Whether the client asked the browser to reload the page since the last `start` (the runner stands in for the reload). |

### Matching

- An expected **object** matches when each of its fields matches the actual one; other actual fields are allowed. `"$absent"` as a value means the field must not be there.
- `"$any"` matches any present value; `"$string"` and `"$number"`, any of that type.
- `"$capture:<name>"` matches any value and keeps it; `${<name>}` later — in a value, a key, or inside a string (`"${counter}:1"`) — stands for it, in expectations and in what is sent.
- **Arrays** match element by element, with the same length; except `scopes`, matched by `#` (each expected scope against the actual one with the same id, and the same number of scopes), and `releasedViews` and `activeViews`, matched as sets.
- A client fixture names the values of a `storage` in clear: in what the client sends, the runner deciphers them with the connection's key before matching; in what the client receives, it ciphers them with that key (a `null` stays a removal).
- In what a host fixture sends, `"$clientKey"` stands for a new P-256 public key the runner makes; in what a client fixture receives, `"$serverKey"` does the same for the host's.

## This repository

The specification of the protocol is [docs/remote-protocol.md](../../../../docs/remote-protocol.md); the reasons behind it are in [docs/architecture-react.md](../../../../docs/architecture-react.md) and the ADRs.

These files are the reference set: a new fixture is written here first. The TypeScript bridge's package carries them in its `conformance/` folder (`scripts/copy-conformance.mjs`, when the package is packed), and an implementation kept in another repository checks its copy against that folder.

Who runs them:

| End | Runner |
|---|---|
| Host (`remote.backend`, the `RemoteDispatcher` — the protocol with no web server — on a connection the test holds) | `HostConformanceTest` in `remote.backend` |
| Host over the WebSocket route (`remote.backend.javalin`, a real server and a real socket; a step after the host closed the socket goes on a new one) | `HostConformanceOverWebSocketTest` in `remote.backend` |
| Kotlin/JS bridge (`remote.bridge.kotlin`) | `ClientConformanceTest` in `remote.bridge.kotlin` (14 and 15 run over the test browser's history) |
| TypeScript bridge (`remote.bridge.typescript`, which the React and the Solid bridges build on) | `conformance.test.ts` (Vitest), each fixture with the Web Crypto channel and with the pure JavaScript one (05 runs only with the pure JavaScript one), through `test/ClientRunner.ts` |
| Solid bridge (`remote.bridge.typescript.solid`) | `conformance.test.ts` (Vitest): 13 with Solid views on screen, the content view's store following its scope field by field, through the TypeScript bridge's `ClientRunner` |
