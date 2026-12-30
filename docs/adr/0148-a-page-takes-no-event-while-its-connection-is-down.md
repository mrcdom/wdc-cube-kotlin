# 0148. A page takes no event while its connection is down

- **Date:** 2026-12-30
- **Status:** Accepted

## Context

When a remote page's socket drops, the page shows that it is not connected (the browser scope's `error`, the reconnection's countdown), but the bridges still took what the user did meanwhile: each event got a request id and waited in the queue, and once a handshake was answered every one of them went out, in order. A "Delete", then a "Cancel", then a menu link clicked while the page said "not connected" ran together, minutes later, against a screen the user no longer saw. A Back or Forward meanwhile was queued the same way, and ran after the reconnection.

A page can hold its own screen while it is down (a shade, everything else inert, a filter on the window's events), but it cannot stop everything: a synthetic click that is not cancelable still follows a link, and a timer, a promise or a call from the console reaches a view's sender with no DOM event at all. Only the bridge sees every event.

## Decision

- **While not connected, the page takes no event of its views.** "Not connected" is from the moment the socket drops until a handshake is answered, for a page one of whose handshakes was answered. A page whose handshake was never answered is not down: it has no view of the host's yet, and its start waits for the connection.
- **The page shows that span, and only it.** The browser scope's `error` (the attempt) is shown from the drop, stays once a new socket opens (its countdown stopped, with no time left), and goes when the handshake is answered, as the page takes events again. Before, it went as soon as a socket opened, while the handshake still had to be answered.
  - `submit` and `submitSilent` are refused: no request id, nothing queued. Both now say whether the event went: `boolean` in the TypeScript bridge (`ScopeCoordinator`, and the React and Solid `bridge` over it), `Boolean` in the Kotlin/JS bridge (`RemoteBridge`).
  - At the drop, the form fields the views set for an event that had not gone are dropped, so that no value from before the drop goes with an event after it (a newer value, set while down, would not be kept). A form field set meanwhile (`setFormField`, `setSecretFormField`) is not kept either.
  - The files those fields name are forgotten with them, and `chooseFiles` keeps no file while down (it returns none). A file named by a request that went before the drop stays: that request goes again. A page that stops forgets every file the user chose (`ClientFiles.clear`).
  - The page's own requests (its start, with its `p.path`, and the keep-alive) are not refused.
  - What went before the drop and saw no answer still goes again after the handshake, as before: the rule is only about what starts while the page is down.
- **A Back or Forward meanwhile is not sent, then or later.** The browser stays at the entry it went to, and the next address the host gives (the answer to a handshake on a started session brings it) takes that entry's place (`replaceState`), so the page and the host agree again. The host keeps its own state: it never navigates from the handshake's `path` on a session it has.
- **No hook.** The page already shows the connection's state from the browser scope's `error`; the bridge tells no view that its event was refused, and the generated senders ignore the result.
- The conformance fixture `client/29-no-event-while-the-connection-is-down.json` shows it, and `client/15-back-across-a-drop.json` now shows the Back that goes nowhere. Every client runner (TypeScript, Kotlin/JS) runs both.

## Consequences

- Nothing the user does while the page says it is not connected runs later. Once the connection is back, the views are drawn again from the host's scopes, and the user acts on what they see.
- A Back made while down is lost: the page returns to the host's address. The entry the browser went back to now holds the host's address, so it may appear twice in the history.
- The wire does not change, nor the host: the rule is the clients'.
- A page whose first socket fails before any handshake is answered shows the attempt but still takes events; it has no view of the host's on screen, so only its own start waits.
- `submit` and `submitSilent` return a value where they returned nothing: source-compatible for every caller that ignores it, a change in the Kotlin/JS bridge's ABI.

## Alternatives considered

- **The host goes to the page's address.** The handshake already carries the page's `path`, and a host that has the session could navigate there when it differs from its own. But that is the Back running later, which is what the rule avoids, and it would make the host navigate from a handshake.
- **A hook for refused events** (`onRefused(vsid, event)`). More API in every bridge, for a case the page's connection notice already covers.
