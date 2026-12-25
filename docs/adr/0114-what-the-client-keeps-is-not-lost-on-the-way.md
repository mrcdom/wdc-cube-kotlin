# 0114. What the client keeps is not lost on the way

- **Date:** 2026-12-24
- **Status:** Accepted

## Context

A review of 2026-12-24 found:

- **The client's secure view**, as it read what it keeps (`EncryptedLocalStorage.initialize` in the TypeScript bridge, `SecureBrowserStorage.load` in `framework-commons` for JS and Wasm):
  - removed an entry that did not decipher even when another write had changed it meanwhile (another tab's; in the TypeScript bridge, this page's too);
  - in the TypeScript bridge, put back into memory a value the page had removed while the read ran;
  - in the TypeScript bridge, kept in memory only, never in the storage, a value set before its key was open.
- **The secure view's key** (`framework-commons`, JS and Wasm) left its IndexedDB connection open, did not guard the read and the add, and left its 3 s timer running once the key came.
- **The host's copy of the client's storage** (`RemoteClientStorage`):
  - A session that stood, whose client came back with no `storage` (a page that keeps nothing), was not compared. What the host kept and the client lacked never went to it: a sign-in token written to a socket that dropped, for one.
  - Reading the client's values gave back a key the application had removed and not yet sent.
  - A value the client held that was not text, or was blank, was skipped, so the client kept it.
- A failed start of the page (`-1`) caught the coroutine's cancellation as a failure.
- The answer to the handshake of a session not made yet echoed the handshake's `requestId`, also to a page that says it is new (`newPage: true`) with another id.
- The React package did not export `OUTDATED_MESSAGE`, which a shell needs to translate the stop text. The registry's `markDirty(session)` named what the view's `markDirty(view)` does.

## Decision

- **A read does not undo a write.** The secure view removes an entry that does not decipher only if it still holds what was read. In the TypeScript bridge, whose secure view the page reaches before it is read, a `set` or a `remove` made while the read runs wins over what was kept, a value set before the key was open is stored once it is, and a second read does nothing. The JS and Wasm views are handed out only once read.
- **The key opens once and closes.** The timer stops and the database closes when the key comes or fails, and a failed read or add gives memory only.
- **A client that comes back holding nothing is compared as one.** A first message after the handshake with no `storage`, or with one that is no object, is reconciled as an empty client: everything the session keeps goes to it again (a session being made keeps nothing yet, and sends nothing). A change waiting to be sent is not undone by what the client kept. A value the client holds that is not text, is blank or does not decipher is replaced by the session's, or removed when the session has none.
- `RemoteBrowserPresenter.start` lets a cancellation through.
- To a new page's handshake (`newPage`, or `requestId` -1), a session not made yet answers `-1`; to another, the handshake's own id.
- The React package exports `OUTDATED_MESSAGE`; the registry's call is `enqueueDirty(session)`.

## Consequences

- A page that reloads with nothing kept gets the session's values in the answer to its first message. A client that could not build what it kept, and sent the message without it, gets every value again, never a removal.
- [remote-protocol.md](../remote-protocol.md) states the reconciliation and the handshake's `requestId` this way.
- `encryptedLocalStorage.test.ts` covers the read that does not undo a write and the entry changed while read; `RemoteClientStorageTest` the empty client, the unreadable value and the change not sent; `DispatcherHandshakeTest` the new page's answer.
