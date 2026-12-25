# 0105. The bridges take and send messages through two queues

- **Date:** 2026-12-24
- **Status:** Accepted

## Context

The TypeScript bridge (`FlushRequestContext`) and the Kotlin/JS one (`RequestChannel`) handled each message of the host as it arrived. The answer to the hello was told apart from the others by two flags (`helloSent`, `helloAnswered`). The connection's key was derived beside the messages that followed it, and what the page keeps for the host waited on that key in a promise of its own. The messages going out had a chain of their own, and the storage the host changed had a third.

The fixtures passed, but the order was spread over three chains and two flags, and three things could be seen:

- **The keep-alive started when the socket opened,** before the host had answered the hello and before there was a session to keep alive.
- **The requests an answer covered were dropped as it arrived,** before it was drawn. A message held for a pending navigation had already cleared them, so the page's busy flag needed a rule of its own while something was held.
- **A message that came right after the hello's answer** could be handled before the connection's key was derived.

## Decision

- **The incoming messages go through one queue** (`inbox`), handled one at a time, in order. The hello's answer is a step of its own (`handleHandshakeAnswer`). It derives the key and only then opens the connection to the requests (`handshaking` ends). An answer that does not have the form of one (no key, another version, no id) closes the socket.
- **`DataSecurity.completeHandshake` says whether it installed the key.** When a newer handshake began while the key was being derived, the answer is for no connection and is ignored.
- **The outgoing requests go through one queue** (`outbox`), one flush at a time. Each flush ciphers its secrets and, in the first message after a handshake, reads what the page keeps. It sends only if its connection is still the current one, open and past its handshake. Otherwise its requests stay queued, and the next handshake sends them again.
- **Nothing goes out before the hello's answer, a keep-alive included.** The keep-alive timer starts with the answer. The first message after it goes at once, with the requests that waited, or a keep-alive when none did.
- **An answer's requests are dropped when it is drawn,** not when it arrives. The hello's answer is the exception: it drops them as it is handled, because the requests sent again after the handshake start after it. A held navigation sets the busy flag when the hold begins, and the requests it answers, still waiting, keep the flag up until it is drawn.
- **What the host changed in the page's storage is deciphered with the key of the connection it came on,** taken when the message is handled in its turn, and kept when the message is drawn, in the order the messages came. In the Kotlin/JS bridge each value's deciphering starts at once (`CoroutineStart.UNDISPATCHED`), so that it takes that key too. A hold may draw a message after its connection is gone, so the key cannot be taken at drawing time.
- **What a socket the page let go of says is ignored:** its close, its errors, and its messages, which are checked at their turn in the queue. A close with 4001 ends the connection (the socket, the handshake) and draws what was held before the page reloads. The rest of the connection's state is reset only when the page stops instead (a second refusal).
- **The TypeScript bridge's tests run in Node** (`test/browserGlobals.ts` gives the few browser globals the bridge reads), and the bridge reads the window's timers, location, history and listeners from `globalThis`. A test checks that the package's entry and what it imports import no React (`coreWithoutReact.test.ts`). The TypeScript conformance runner waits on the bridge's own queue (`whenIdle`) once a message is handed to it.

## Consequences

- The two bridges handle the same messages in the same order, with the same steps. All the client fixtures pass on both, with each channel cryptography.
- The order is in two places, one per direction. The busy flag of a held navigation has one rule left: it is set when the hold begins.
- A keep-alive goes out only once there is a session; a page whose hello is not answered sends nothing.
- The TypeScript bridge no longer needs jsdom to be tested; the React package still uses it for its views.
