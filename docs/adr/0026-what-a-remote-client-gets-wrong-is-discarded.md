# 0026. What a remote client gets wrong is discarded, not shown to its user

- **Date:** 2026-12-01
- **Status:** Accepted

## Context

The remote host reads what any client of its WebSocket sends. A message it could not take — one that is not JSON, an event code no action is bound to, a form value that does not convert, a password that does not decipher, a `requestId` such as `1e20` — was handled as a failure of the host: an `ERROR` in the log, and the alert "Unexpected error" on the user's screen. The text of that alert was the subject of [0022](0022-remote-alerts-in-the-users-language.md), whose browser test caused it with a message that was not JSON.

None of that is a failure of the host, and none of it is something the user did: it is what a client that is wrong, out of date or hostile sends. Treating it as a failure fills the log with errors anyone on the network can cause, and shows users an alert about nothing they can act on. One case did real harm: `1e20` was rounded to the largest id there is and remembered as the last request run, after which every request of the session was discarded as a repeat, until the page was reloaded.

A client that goes away was reported the same way: its socket failing under the host's answer was an error and an alert, which the user saw on reconnecting.

## Decision

**What a client gets wrong is the client's mistake: the host discards it, writes one line in its log (a warning), shows no alert, and the session goes on.** The specification says what each case is ([conformance](../../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/conformance/README.md)).

- **A message that is not one of the protocol's is not read** (`RemoteProtocol.malformed`, checked by the WebSocket route): not a JSON object; a `requestId` that is no whole number from 0 to 2^53−1; an `event` that is no list of strings; a `ping` that is no boolean; a `clientKey` that is no string.
- **An event the host cannot take is skipped** — `ClientInputException`, in `framework-cube`: the code is not handled (`Scope.dispatch`), a form value does not convert (`FormParam.read`), a ciphered value does not decipher (`RemoteDataSecurity.b64Decipher`). The view is sent again as it is.
- **A client that goes away is routine**: a connection failing under a read or a write (an `IOException`) is logged at debug, and what the host did not get to send waits for the client's next connection.
- **An unexpected error is still shown**: an action that fails for any other reason reaches the user through the application's `alertUnexpectedError`, as before.

## Consequences

- No message a client sends makes the host log an error or alert a user. The browser test of 0022's alert can no longer cause it from the page: it plays the host for that one message, and the host's side of the alert is checked by a test of its own.
- A wrong client is harder to notice from the browser: its mistakes are in the host's log, as warnings.
- A host of the protocol in another language has a fixture for it (`host/05-what-a-client-gets-wrong.json`).
