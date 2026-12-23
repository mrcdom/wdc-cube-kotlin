# 0074. What an action changes while it runs goes out before its answer

- **Date:** 2026-12-22
- **Status:** Accepted; amended by [0084](0084-an-actions-progress-goes-at-once-with-the-address.md): the progress goes at once, with the address and `pending`, and also while counted loads are on their way.

## Context

A remote session answers one client message at a time: it runs what the user typed and the events, then writes the answer with the scopes that changed. Its lock (`messageLock`) was held for the whole message, and the registry's flush, which sends what changed outside a message every 50 ms, only tried it: while a message ran, the flush waited for the next sweep. So the client saw nothing of an action until it ended. A sign-in that waits on the server sets the login's `loading` first and clears it at the end: both changes reached the client in the same answer, and the user never saw that the page was working.

The Java framework's host sends during the action: its request does not hold the host's lock while the events run, a background flush writes what they changed so far, and a separate write lock keeps one write at a time. It does not compute the presenters' derived state while the events run, because a navigation halfway would get it wrong. The two frameworks are to be the same architecture, and the user chose to send during the action, as in Java.

## Decision

**While a message's events run, the flush writes what they changed so far.** `RemoteApplicationSupport` keeps two locks:

- `messageLock`, held for a whole client message, as before: one message at a time, in the order they came;
- `writeLock`, held for each write: the answer to a message, or a flush.

A session is `dispatching` from the moment its message passes the handshake, the start of the session and the check of a request already run, until its events are done. A flush that finds the message lock taken writes only if the session is `dispatching` and no other write is under way; otherwise it waits for the next sweep, as before.

**A progress write is not the answer.** It carries the id of the last request answered, never the one running, so the client does not take it for the answer, nor drop the running request from its queue. It leaves out two things that the answer brings once the events are done:

- the presenters' derived fields (`commitComputedState`), which a navigation halfway would compute wrong;
- the address, which a navigation halfway has not published.

**No progress while a navigation's counted loads are on their way.** A navigation that starts counted loads has its new screen built before its data come; its answer, with the address and `pending`, makes the client hold that screen until they do ([0051](0051-a-remote-client-holds-a-navigation-until-its-loads-come.md)). A progress write carries no address, so the client would draw it at once, empty. While `deliveriesPending` is above zero, the flush leaves the progress to the answer.

**A view's request to go whole is not lost to a progress write.** The events may ask that a view go whole again (`resend`, when what the client sent was not taken) while a progress write writes it. The request is a flag of its own, which the writer takes before it writes: a request made during the write stays for the next one.

**Nothing is flushed into a handshake or into the start of a session.** The client gets nothing before their answers: the handshake's answer brings the host's key, and the start's answer brings the first screen.

## Consequences

- The user sees the progress of a slow action: the login's "loading" while the sign-in waits on the server, as in Java.
- Writes are still one at a time, so a view born while a scope is written goes in the write that refers to it. Reads of the scopes while the events change them were already the case: the answers of loads off the turn ([0050](0050-a-load-runs-off-the-turn-of-the-actions.md)) change them while a flush writes, and a field changed during a write is not lost (the scope's stamp, [0061](0061-a-scope-goes-as-a-patch-of-what-changed.md)). What is new is the view's own state, which only the events and the answer touched before, one after the other; it now has the `resend` flag above, and a refusal of the protocol writes under the write lock too.
- A navigation's intermediate states can reach the client: the scope of the place it is leaving, changed by its last steps, before the answer brings the new one. The answer corrects whatever a navigation that failed had changed and undid.
- The wire does not change: the bridges already took a message under an older request id, from a flush between requests, as a write that is not the answer.
- `ProgressFlushTest` covers it: a flush while an event waits sends `loading: true` under the last request answered, without the derived fields and without the address, which a navigation published before it; the answer brings the rest, the address included. While a navigation's counted load is on its way, a flush sends nothing.

### Where Kotlin differs from Java

- Java's request marks a dispatch on its host lock and releases it while the events run; Kotlin keeps its message lock for the whole message and lets only the flush through, so a handshake, a start, or a second message never interleave with one that runs.
- Java's host flushes at once when a scope changes during a request (`triggerImmediateFlush`, 16 ms apart); Kotlin's progress goes with the registry's sweep, every 50 ms.
- Java's flush writes no `requestId` at all; Kotlin's carries the last one answered, as its flushes always did.
- Java's progress carries the address when it changed, so the client still holds a navigation with counted loads under way. Kotlin's never carries it, because a navigation publishes its address only at the end of its action; instead, no progress goes while counted loads are on their way.

## Alternatives considered

- **Keep the answer whole**: simpler, and each message shows a finished state, but the user sees nothing of a slow action, and the two frameworks behave differently.
- **Release the message lock while the events run**, as in Java: a second message could start before the first is answered, which the one-message-at-a-time rule of the protocol forbids here.
