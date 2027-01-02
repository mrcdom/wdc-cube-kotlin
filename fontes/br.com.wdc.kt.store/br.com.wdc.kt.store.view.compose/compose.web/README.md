# compose.web

**Web** entry point of the Compose application. Compiles to **wasmJs** and runs in the browser through the webpack dev server (port 8082).

```bash
cd fontes && ./gradlew :view-compose-web:wasmJsBrowserDevelopmentRun
```

The webpack proxy forwards `/api/*` and `/image/*` to the backend on port 8080 (another one: the `BASE_URL` environment variable).

`./deploy.sh` (no options) builds the production bundle (`wasmJsBrowserDistribution`) and copies it to `fontes/work/deployment/compose/`, with a gzip copy next to each `.js`, `.css` and `.wasm` (and `context.html`, the client's description on the backend's landing page); the backend serves it at `http://localhost:8080/compose/`. Run it again whenever the views or what they depend on change. The app talks to the backend it was loaded from (the page's origin) and needs it started with `security.jwt.secret` (it signs in through the session's actions, `/api/auth/*`).

- **Language:** the browser's (`Locale.current`): Brazilian Portuguese or, for any other, US English.
- **Session:** the app's API session (`app.session`, `UserSession`) lives in memory; only the persistent token of the sign-in is kept, in `window.localStorage` through the secure view of `BrowserClientStorage` (namespace `store.compose-web:`; AES-256-GCM under a key the page cannot export, kept in IndexedDB), so a reload or a later visit opens a new session with it (`app.resumeSession()`). The saved cart is in `window.sessionStorage` and ends with the tab. `main()` reads both storages first (their factories suspend), then starts the app. When the server no longer renews the session, the app goes back to the login with a notice.
- **Address:** the place and its parameters are in the hash (`#home`, `#product?pr-id=1&sign=…`). The first navigation, and every change of the hash (back, forward, an edited address), run as an action of the application (`StoreApplication.launchNavigation`): an address change waits for the action in progress instead of navigating in the middle of it.
- **Headless testing:** Compose draws on a canvas through WebGL; headless Chrome needs `--use-angle=swiftshader --enable-unsafe-swiftshader` (not `--disable-gpu`).

## Navigation Security — HMAC Signing of Intents

In a SPA (Single Page Application), the navigation state is exposed in the URL
(hash fragment). A malicious user could edit the hash by hand to reach screens
or parameters the application never offered them.

To mitigate this, every navigation is signed with **HMAC-SHA256** and the signature
is included as the `sign` parameter in the hash fragment. When a navigation arrives
(including F5 or the back button), the signature is verified locally before
access to the screen is allowed.

### Model: a Per-User HMAC Secret

The design follows the **AWS Signature V4** model — one secret shared between
the server and the user's sessions, with no round trips to the backend to sign
or verify:

```mermaid
sequenceDiagram
    participant S as Server
    participant C as Client (Browser)

    C->>S: sign-in or resume
    S->>C: the session's tokens
    C->>S: GET /session/intent-key
    S->>S: loads or generates the secret (32 bytes)
    S->>C: { key }
    C->>C: keeps the secret in the application (memory)

    Note over C: Navigation
    C->>C: HMAC-SHA256(key, intentString)
    C->>C: Base62 encode → sign param
    C-->>C: #place?param=x&sign=ABC

    Note over C: Verification (hashchange / F5 / back)
    C->>C: recomputes HMAC and compares
    C->>C: fallback: tries the anonymous key
```

1. **After a sign-in or a resume**, the application asks for the user's secret with the
   Store's own action, `GET /session/intent-key` (`IntentKeyQuery`), in
   `StoreApplication.sessionStarted`. Only a client that signs its addresses asks
   (`signsItsAddresses`, which this one sets). The backend loads (or generates and
   persists) the secret in the `EN_USER_INTENT_SECRET` table through `IntentSecretStore`.
   The secret is permanent per user — once created, it never changes. A secret that
   cannot be read leaves the client signing with the anonymous key.
2. **The client** keeps the secret in the application (`StoreApplication.intentSignKey`,
   in memory only, gone when the session ends); `getSigningKey()` in `Main.kt` reads it.
3. **When navigating**, `Main.kt` computes `HMAC-SHA256(key, intentString)` and
   encodes the result in Base62 (URL-safe). The resulting hash looks like:
   `#product?pr-id=42&sign=7kT9x...`
4. **When verifying** (hashchange, F5, back/forward), the HMAC is recomputed and
   compared — all locally, with no call to the server.

### Anonymous User

Before login, a fixed key (`ANONYMOUS_SIGN_KEY`) signs the public screens.
After login, the user's secret takes over. On verification, both keys are tried
to support the transition (e.g. a public URL signed with the anonymous key and
verified after login).

### Session Restore (F5)

On page refresh, the session is resumed from the persistent token kept in
the browser's storage **before** the first address is verified (`app.resumeSession()`,
first thing in the initial `launchNavigation` of `main()`): the new session
reads the user's secret again. This ensures that URLs signed with the user's
secret are verified correctly, without falling back to the anonymous key.

An address whose signature does not verify is not followed: the hash is put
back to the current place, or to the root when there is none yet.

### Flow in the Code

| Step | File | Function/Field |
|---|---|---|
| Secret generation | `IntentSecretStore.kt` | `getOrCreate(userId)` — persists in `EN_USER_INTENT_SECRET` |
| Transport | `IntentKeyQuery` (`:store-api`, `session`) | `GET /session/intent-key`, after a sign-in or a resume |
| Client storage | `StoreApplication.kt` (`:store-presentation`) | `intentSignKey`, in memory |
| F5 persistence | `StoreApplication.kt` | the persistent token only (`StorageKeys.AUTH_TOKEN`, in `clientPersistentStore().secure()`) |
| Restore before go | `Main.kt` | `app.resumeSession()` in `main()`, before the first address |
| Local signing | `Main.kt` | `signIntent()` → `CryptoProvider.hmacSha256()` + `Base62` |
| Local verification | `Main.kt` | `verifyIntent()` — tries the user's secret, anonymous fallback |

### Limitations

- **It does not replace server-side authorization.** Each action carries the
  JWT, and its implementation acts only for the caller (see [Security architecture](../../../../docs/security-architecture.md)).
  Intent signing is a defense-in-depth layer in the UI.
- **The anonymous key is fixed and known.** Public screens have no real protection
  against URL tampering — which is acceptable, since they are public.

### Session Persistence

Authentication sessions (the user, its role names, the refresh token and the
expiry) are persisted in the database's `EN_USER_SESSION` table. This means that **restarting the
server does not invalidate existing sessions** — the client keeps navigating
normally without having to re-authenticate.

Each login creates an independent session identified by a UUID (`sessionId`),
which is included as the `sid` claim in the JWT. This allows **multiple
simultaneous sessions per user** (e.g. different tabs, different devices).

The intent HMAC secret is also permanent per user (persisted in
`EN_USER_INTENT_SECRET`), so signed URLs stay valid even after a server
restart.
