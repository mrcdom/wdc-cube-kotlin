# 0026. What a remote client gets wrong is discarded, not shown to its user

- **Date:** 2026-12-01
- **Status:** Accepted. Amended by [0087](0087-the-handshake-carries-no-ping.md): the protocol has no `ping`, so a `ping` that is no boolean is one more unknown field, not a malformed message. The scope's `onSync` it names is gone since [0152](0152-a-form-field-is-one-declaration-of-the-scope.md): what a view types is a form field, and a name its form data holds that the scope does not declare is the client's mistake too.

## Context

The remote host reads what any client of its WebSocket sends. A message it could not take — one that is not JSON, an event code no action is bound to, a form value that does not convert, a password that does not decipher — was handled as a failure of the host: an `ERROR` in the log, and the alert "Unexpected error" on the user's screen. The text of that alert was the subject of [0022](0022-remote-alerts-in-the-users-language.md), whose browser test caused it with a message that was not JSON.

None of that is a failure of the host, and none of it is something the user did: it is what a client that is wrong, out of date or hostile sends. Treating it as a failure fills the log with errors anyone on the network can cause, and shows users an alert about nothing they can act on. One case did real harm without any alert: a `requestId` of `1e20` was rounded to the largest id there is and remembered as the last request run, after which every request of the session was discarded as a repeat, until the page was reloaded.

A client that goes away was reported the same way: an error of its socket — failing under the host's answer, timing out, carrying a frame too large — was an error and an alert, which the user saw on reconnecting.

## Decision

**What a client gets wrong is the client's mistake: the host discards it, writes one line in its log (a warning), shows no alert, and the session goes on.** The specification says what each case is ([conformance](../../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/conformance/README.md)).

- **A message that is not one of the protocol's is not read** (`RemoteProtocol.malformed`, checked by the WebSocket route): not a JSON object; no `requestId`, or one that is no whole number from 0 to 2^53−1 (`-1` in a handshake); an `event` that is no list of strings; a `ping` that is no boolean; a `clientKey` that is no string.
- **An event the host cannot take is skipped** — `ClientInputException`, in `framework-cube`: the code is not handled (`Scope.dispatch`), a form value does not convert (`FormParam.read`), a ciphered value does not decipher (`RemoteDataSecurity.b64Decipher`). The view is sent again as it is.
- **An error of the connection is the connection's**: failing under a read or a write (an `IOException`, logged at debug), or anything else the WebSocket reports — an idle timeout, a frame too large or not UTF-8 (a warning). None raises an alert. A send to a socket that is going away may fail without the host knowing (Jetty tells a callback, not the caller), so the host does not count on noticing: **a new connection gets every view again**, with its handshake's answer.
- **A connection is the session's from its handshake** (`RemoteApplicationSupport.receive`), and a message of any other connection is not read: one whose socket another replaced is ignored, one that has not said hello is told the host cannot talk to it.
- **An unexpected error is still shown**: an action that fails for any other reason reaches the user through the application's `alertUnexpectedError`, as before.

## Consequences

- What a client sends, or how its connection fails, no longer makes the host log an error or alert a user; an application's own failure while handling it — in an action, or in a scope's `onSync` — still does. The browser test of 0022's alert can no longer cause it from the page: it plays the host for that one message, and the host's side of the alert is checked by a test of its own.
- A wrong client is harder to notice from the browser: its mistakes are in the host's log, as warnings.
- A host of the protocol in another language has a fixture for it (`host/05-what-a-client-gets-wrong.json`).
