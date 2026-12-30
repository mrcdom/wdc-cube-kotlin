# Cube + Compose Architecture — Integration with Compose Multiplatform

## Contents

- [Overview](#overview)
- [Bridge Layer](#bridge-layer)
  - [useScope — the Updater and the Lifecycle](#usescope--the-updater-and-the-lifecycle)
  - [The Paint Cycle](#the-paint-cycle)
  - [safeCall — Serialized Asynchronous Execution](#safecall--serialized-asynchronous-execution)
  - [RenderSlot — View Composition](#renderslot--view-composition)
- [The View Catalog](#the-view-catalog)
- [Complete Flow: From Action to Pixel](#complete-flow-from-action-to-pixel)
- [View Implementation Pattern](#view-implementation-pattern)
- [Slot Mechanism in Compose](#slot-mechanism-in-compose)
- [Per-Platform Initialization](#per-platform-initialization)
  - [Desktop (JVM)](#desktop-jvm)
  - [Web (wasmJs)](#web-wasmjs)
  - [Android](#android)
  - [iOS](#ios)
  - [A session that ends](#a-session-that-ends)
- [Deep-Linking and History (Web)](#deep-linking-and-history-web)
- [Loading Pattern](#loading-pattern)
- [Theme and Texts](#theme-and-texts)

---

## Overview

Cube integrates with Compose Multiplatform through a small **bridge layer** (`bridge/` in `:view-compose`). It solves four problems:

1. **Recomposition** — how to tell Compose that a scope changed, without `MutableState` in presenters
2. **Lifecycle** — when a view starts and stops listening to its scope, without anyone releasing views
3. **Threading** — how to run presenter logic off the UI thread, keeping the UI responsive
4. **Hierarchical composition** — how to render a child view inside a parent view, without coupling

A Compose view is a **function of its scope** — `@Composable fun CartView(scope: CartScope)` — with no object behind it, as in the TypeScript version of the framework. The presenter stays **pure Kotlin**: it knows nothing about Compose and imports no `androidx` package.

```mermaid
graph LR
    subgraph "Pure Kotlin (commonMain)"
        P[Presenter] --> S[Scope]
    end

    subgraph "Compose (view module)"
        V["@Composable CartView(scope)"] --> US["useScope(scope)"]
        US -->|"setUpdater while drawing,<br/>clearUpdater on leave"| S
        US --> PC["paint counter: MutableIntState"]
        SCH[ViewUpdateScheduler] -->|"flush: counter++"| PC
        PC -->|recomposition| V
        V -->|reads| S
    end

    S -->|"field changed → markDirty"| SCH
```

---

## Bridge Layer

### useScope — the Updater and the Lifecycle

Every view starts with `useScope(scope)`. It keeps a paint counter (`MutableIntState`) for that view, reads it (so Compose recomposes the view when it changes), and installs itself as the scope's **updater** (`scope.setUpdater`) as it starts drawing — in the composable's body, before it reads the scope, so no change is lost. On each change, the scope calls the updater, which marks the counter dirty in the `ViewUpdateScheduler`. When the view leaves the composition, a `DisposableEffect` takes the updater back (`clearUpdater`, which does nothing if another view has installed its own since).

```kotlin
@Composable
fun <S : Scope> useScope(scope: S): S {
    val painted = remember(scope) { mutableIntStateOf(0) }
    val updater: () -> Unit = remember(scope) { { ViewUpdateScheduler.markDirty(painted) } }
    painted.intValue // read here, so the scheduler's bump recomposes this view
    scope.setUpdater(updater)
    DisposableEffect(scope) {
        onDispose {
            scope.clearUpdater(updater)
            ViewUpdateScheduler.removeDirty(painted)
        }
    }
    return scope
}
```

So **no view is released by hand**: the composition is the lifecycle, and Compose drops what leaves the screen. A view on screen draws its scope; a view that left does not. A scope has one updater, so one view draws a scope at a time (the Home draws each panel in its compact *or* its wide layout, never both). The technologies that keep view objects (native iOS and Android, the remote React host) release them themselves — see [architecture-cube.md](architecture-cube.md#the-views-and-their-lifecycle).

### The Paint Cycle

`ViewUpdateScheduler` collects the dirty views and paints them once per cycle. A change schedules a flush on the presenters' dispatcher (once per round, like `requestAnimationFrame` on the web), so a change made outside a view action — the initial navigation, a timer — still reaches the screen; `safeCall` also flushes when the action ends. The flush:

1. runs the application's `commitComputedState()` once (every live presenter's) — what it changes marks views dirty and joins the same cycle;
2. bumps the paint counter of each dirty view, which Compose recomposes on the UI thread.

```mermaid
sequenceDiagram
    participant BG as Presenter dispatcher
    participant P as Presenter
    participant S as Scope
    participant SCH as ViewUpdateScheduler
    participant C as Compose Runtime

    BG->>P: action() via safeCall
    P->>S: scope.field = newValue
    S->>SCH: updater → markDirty(counter)
    Note over SCH: flush(): app.commitComputedState(), then the dirty counters
    SCH->>C: counter.intValue++ (snapshot change)
    C->>C: recomposes the views that read the counter
    Note over C: the view reads the scope as it is now
```

Several changes in a row cost one recomposition per view. The dirty set is touched only on the presenters' single-threaded dispatcher; the composition (UI thread) reaches it through `removeDirty`, which launches on it.

### safeCall — Serialized Asynchronous Execution

`safeCall` (a top-level function of the bridge) dispatches a scope action to the application's **coroutine with parallelism limited to 1** (`StoreApplication.presenterScope`, reached through the scheduler):

```kotlin
fun safeCall(action: suspend () -> Unit) {
    ViewUpdateScheduler.safeCall(action)   // presenterScope.launch { try action() catch → alertUnexpectedError finally flush() }
}
```

The view calls the action fields of its scope: `safeCall { scope.onBuy() }`. Each action has its own guard in the presenter (an unhandled failure becomes the application's unexpected-error alert: in the user's language: the text of its code for an action's failure, else the message `error.unexpectedWithCause` with the cause as it is), so the `catch` only sees failures of the view's own code.

The actions of an application run one at a time (`CubeApplication.runAction`), even while one of them waits on the network: a second click waits for the first action to end.

| Property | How |
|----------|-----|
| **Free UI thread** | The action runs in the background — the interface stays responsive |
| **Serial execution** | `limitedParallelism(1)` — scope mutations never run concurrently; the action guard runs one action at a time |
| **Linear code in the presenter** | The presenter writes linear `suspend` code, with no callbacks |
| **Captured errors** | Unhandled exceptions are delegated to `StoreApplication.alertUnexpectedError()` |

```mermaid
sequenceDiagram
    participant UI as UI Thread
    participant Q as Queue (limitedParallelism=1)
    participant BG as Background Thread

    UI->>Q: safeCall { scope.onAddToCart(1) }
    UI->>Q: safeCall { scope.onBuy() }
    Note over UI: UI free, both queued

    Q->>BG: onAddToCart()
    Note over BG: Runs to completion
    BG-->>Q: done

    Q->>BG: onBuy()
    Note over BG: Runs sequentially
    BG-->>Q: done
```

### RenderSlot — View Composition

`RenderSlot(scope)` draws the view of a scope (nothing for `null`), found in the catalog the entry point provides (`LocalScopeComposables`), keyed by the scope:

```kotlin
@Composable
fun RenderSlot(scope: Scope?) {
    if (scope == null) return
    val views = LocalScopeComposables.current
    key(scope) { views.Render(scope) }
}
```

The parent's scope holds the child's **scope**, and the parent view hands it to the slot: `RenderSlot(scope.content)`. Views in slots are **independent of their parent**: the Compose compiler (strong skipping) skips `RenderSlot` while it gets the same scope, and remembers the lambdas created in a render, so a parent repaint repaints neither the child in the slot nor a child that receives `{ scope.onX(id) }`. The key makes a different scope in the same slot a new view, with fresh `remember` state (the quantity being chosen on another product starts over).

In a list, key each row **where the list calls it**, so a row keeps its view when the rows before it come or go (the key inside `RenderSlot` only tells apart the scopes of one slot):

```kotlin
for (row in scope.rows) key(row) { RenderSlot(row) }
```

`RecompositionTest` (jvmTest of `:view-compose`) pins all of this down: the parent does not repaint the child, the child does not repaint the parent, another scope in the slot is a new view, a view that left the screen is not painted again, rows repaint one by one and keep their views when the list changes.

---

## The View Catalog

Presenters do not create views. The Compose layer has **one catalog** (`ScopeComposables`: scope class → composable), `storeViews` in `views/StoreViews.kt`, and one root composable that provides it and draws the root scope:

```kotlin
val storeViews: ScopeComposables = ScopeComposables()
    .register<RootScope> { RootView(it) }
    .register<LoginScope> { LoginView(it) }
    .register<HomeScope> { HomeView(it) }
    .register<CartScope> { CartView(it) }
    .register<CartItemScope> { CartItemView(it) }
    .register<ProductScope> { ProductView(it) }
    .register<ReceiptScope> { ReceiptView(it) }
    .register<ProductsPanelScope> { ProductsPanelView(it) }
    .register<PurchasesPanelScope> { PurchasesPanelView(it) }
    .register<ConfirmScope<*>> { ConfirmView(it) }
    .register<AlertScope<*>> { AlertView(it) }

@Composable
fun StoreApp(app: StoreApplication) {
    CompositionLocalProvider(LocalScopeComposables provides storeViews) {
        RenderSlot(app.rootScope)
    }
}
```

Every Compose entry point (web, desktop, Android, iOS) shows `StoreApp(app)`.

```mermaid
graph TD
    subgraph "Presenter (commonMain)"
        LP["LoginPresenter<br/>AbstractCubePresenter&lt;StoreApplication, LoginScope&gt;(app, LoginScope())"]
    end

    subgraph "View (view-compose)"
        RS["RenderSlot(rootScope.content)"]
        CAT["storeViews<br/>LoginScope → LoginView(it)"]
        LV["@Composable LoginView(scope)"]
    end

    LP -->|"showInParent(scope)"| RS
    RS -->|"LocalScopeComposables"| CAT
    CAT --> LV
    LV -->|"reads scope, calls scope.onEnter"| LP
```

This lets:

- The presenter **not know** any view: it only shows its scope
- Different view layers draw **different views** for the same scope (Compose, native, the remote host)
- A new screen be registered **once per view layer**; a scope with no view in the catalog fails naming its class

---

## Complete Flow: From Action to Pixel

```mermaid
sequenceDiagram
    actor User as User
    participant View as LoginView (Compose)
    participant SC as safeCall (BG thread)
    participant P as LoginPresenter
    participant S as LoginScope
    participant API as REST Backend
    participant SCH as ViewUpdateScheduler
    participant CR as Compose Runtime

    User->>View: Clicks "Sign in"
    View->>SC: safeCall { scope.onEnter() }
    Note over View: UI thread released

    SC->>P: onEnter → onEnter() (guarded)
    P->>S: scope.loading = true
    S->>SCH: markDirty (LoginView's counter)
    Note over SCH: flush: commitComputedState(), counter++
    SCH->>CR: snapshot change → recomposition
    Note over View: Renders: spinner + disabled fields

    P->>API: app.session.signIn(userName, password) — the session's actions, SCRAM over /api/auth
    API-->>P: SignedIn: the user (id, name, roles) and the session's tokens

    P->>P: app.startSession(signedIn.user, signedIn.persistentToken), then HomeKeys(app).flip()
    P->>S: scope.loading = false
    Note over P: CubeNavigation commit → HomePresenter created,<br/>LoginPresenter released
    Note over View: RootScope.content = HomeScope → RenderSlot draws HomeView.<br/>LoginView leaves the composition and takes its updater back
```

---

## View Implementation Pattern

Every Compose view follows the same pattern:

```kotlin
@Composable
fun LoginView(scope: LoginScope) {
    // (1) Subscribes to the scope while on screen
    useScope(scope)
    val messages = LocalMessages.current  // the UI texts in the platform's language

    // (2) Reads the scope it draws
    val loading = scope.loading

    // (3) remember for local UI state (text fields): fresh for each scope, since the slot keys it
    var userName by remember { mutableStateOf(scope.userName ?: "") }

    // (4) Renders the UI by reading the scope
    OutlinedTextField(
        value = userName,
        onValueChange = {
            userName = it
            scope.userName = it  // ← direct mutation of the scope
        },
        enabled = !loading,
    )

    // (5) Actions are fields of the scope, called via safeCall
    Button(
        onClick = { safeCall { scope.onEnter() } },
        enabled = !loading,
    ) {
        if (loading) CircularProgressIndicator() else Text(messages.loginSignIn())
    }
}
```

**Key points:**

| Step | What it does | Why |
|------|--------------|-----|
| `useScope(scope)` | Installs the view as the scope's updater while it is in the composition | Without it, the view does not recompose when its scope changes |
| `scope` | The scope the slot passed | Read directly — no copies, no mapping, no reference to the presenter |
| `remember` | Keeps local UI state | Text fields need local state for smooth typing |
| `scope.userName = it` | Direct mutation | The scope is mutable by design — simplicity > ceremony |
| `safeCall { scope.onX(...) }` | Dispatches the action to the background | Free UI thread, guaranteed serial execution |

---

## Slot Mechanism in Compose

The slot connects parent and child presenters without direct coupling: the child hands its **scope** to the parent, which keeps it in a field of its own scope; the parent's view draws it with `RenderSlot`.

```mermaid
sequenceDiagram
    participant Root as RootPresenter
    participant Intent as CubeIntent
    participant Home as HomePresenter
    participant RootScope
    participant RootView as RootView Compose

    Note over Root: applyParameters deepest=false
    Root->>Intent: withParentSlot(contentSlot) (RootKeys)
    Note over Root: contentSlot callback:<br/>s -> scope.content = s

    Note over Intent: RestrictedPresenter (the guard) passes the slot through untouched
    Note over Home: applyParameters deepest=true, init=true
    Home->>Intent: showInParent(scope) (HomeKeys)
    Intent-->>Home: contentSlot
    Home->>Root: contentSlot.setScope(homeScope)
    Root->>RootScope: scope.content = homeScope
    RootScope->>RootView: updater → markDirty → recomposition
    Note over RootView: RenderSlot(scope.content) draws HomeView
```

**In the RootPresenter code** (the root of the place tree is a presenter like the others; its scope is the application's `rootScope`, which the view layer binds before the first navigation):

```kotlin
class RootPresenter(app: StoreApplication) : AbstractCubePresenter<StoreApplication, RootScope>(app, app.rootScope) {

    // Callback that receives the child's scope and stores it in the root scope
    private val contentSlot = ScopeSlot { if (scope.content !== it) scope.content = it }

    // The first step of every navigation
    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        if (initialization) app.resumeSession()  // once per run: a new session from the persistent token, if one is kept
        if (deepest) {                           // navigation to the root itself: the restricted area decides (home or login)
            RestrictedKeys(app, intent).flip()
            return false
        }
        // Publishes the slot in the intent so the next step can use it
        RootKeys(app, intent).withParentSlot(contentSlot)
        return true
    }
}
```

**In the RootView code (Compose):**

```kotlin
@Composable
fun RootView(scope: RootScope) {
    useScope(scope)

    Box(modifier = Modifier.fillMaxSize()) {
        RenderSlot(scope.content)  // ← draws the child view
        // scope.errorSeq changed → a snackbar with messages.text(scope.errorMessage), over the content (one per error)
    }
}
```

`RootScope.content` has type `Scope` — neither the root presenter nor the root view knows whether it is the home or the login; the catalog picks the view. The same holds for the Home's content and its two panels (segments: `HomeScope.productsPanel`, `purchasesPanel`), and for the cart rows (`CartScope.rows`, each drawn by `CartItemView`).

---

## Per-Platform Initialization

Each platform has an entry point that follows the same pattern:

```mermaid
sequenceDiagram
    participant Main as Entry Point
    participant Plat as Platform Config
    participant App as StoreApplication
    participant Compose as Compose Runtime

    Main->>Plat: Configures JSON, HTTP, Crypto, Scheduler
    Main->>App: Creates the application instance
    Main->>App: ViewUpdateScheduler.initialize { app }
    Main->>App: app.launchNavigation { RootKeys(app).flip() } → initial navigation
    Main->>Compose: Shows StoreApp(app)
```

The first navigation goes through `StoreApplication.launchNavigation { }`: it runs in the presenters' scope, as an action of the application, so the entry point does not wait for the network — the root view is shown right away and repaints when the navigation arrives — and a failure becomes the unexpected-error alert instead of stopping the application ([ADR 0029](adr/0029-a-failed-navigation-ends-before-what-follows-it.md)). On its first navigation the application resumes the session with the persistent token of the last sign-in, if the application's persistent client storage keeps one (`clientPersistentStore().secure()`; `StoreApplication.resumeSession`, `SessionResume`): a new session, for the user as they are now. `initializePlatform` answers the runner of the actions (`StoreApiClient.connect`), which carries the token of the application's session (`app.session.accessToken`).

### Desktop (JVM)

```kotlin
fun main() {
    lateinit var app: DesktopStoreApplication
    // JSON, HTTP, Crypto, Scheduler; baseUrl is the system property "baseUrl"; the calls carry the session's token
    val actions = initializePlatform(baseUrl) { app.session.accessToken }

    app = DesktopStoreApplication(actions)
    ViewUpdateScheduler.initialize { app }
    app.launchNavigation { RootKeys(app).flip() }  // the network is awaited off this thread

    application {
        Window(title = "WDC Store", ...) {
            StoreTheme {
                StoreApp(app)
            }
        }
    }
}
```

- `ScheduledExecutor`: Swing `javax.swing.Timer`
- Client storage ([ADR 0056](adr/0056-what-the-application-keeps-on-the-client.md)): the session's in memory (the framework's default); the persistent one `PreferencesClientStorage` (the user's `Preferences` node of the app's package), whose secure view ciphers the persistent token with AES-256-GCM under a key kept in the same node — the sign-in survives closing the app
- Backend address: `./gradlew :view-compose-desktop:run -PbaseUrl=<url>` (default `http://localhost:8080`)
- `updateHistory()`: no-op (no browser)
- UI language: the JVM's default locale (`-Duser.language=pt -Duser.country=BR` for pt-BR), read by `StoreTheme` through `Locale.current`; `DesktopLanguageTest` (jvmTest) draws the views under pt-BR, en-US and a language without a catalog

### Web (wasmJs)

```kotlin
fun main() {
    // the stores are read first: their secure views decipher what they keep as they are made
    MainScope().launch {
        start(
            session = BrowserClientStorage.session("store.compose-web:"),
            persistent = BrowserClientStorage.persistent("store.compose-web:"),
        )
    }
}

private fun start(session: ClientStorage, persistent: ClientStorage) {
    lateinit var app: ComposeStoreApplication
    val actions = initializePlatform(baseUrl) { app.session.accessToken }

    app = ComposeStoreApplication(actions, session, persistent)  // clientSessionStore(), clientPersistentStore()
    ViewUpdateScheduler.initialize { app }

    app.launchNavigation {
        app.resumeSession()  // the user's intent signing key, before the first address is verified
        val hash = getLocationHash()
        if (hash.isNotBlank()) app.safeGo(hash) else RootKeys(app).flip()
    }

    jsOnHashChange {
        app.launchNavigation {
            val newHash = getLocationHash()
            if (newHash != app.fragment) {
                if (newHash.isNotBlank()) app.safeGo(newHash) else RootKeys(app).flip()
            }
        }
    }

    ComposeViewport(document.getElementById("ComposeTarget")!!) {
        StoreTheme {
            StoreApp(app)
        }
    }
}
```

- `ScheduledExecutor`: `setTimeout`
- Client storage: `BrowserClientStorage` under the namespace `store.compose-web:` — the session's over `window.sessionStorage` (the cart), the persistent one over `window.localStorage`, whose secure view keeps the persistent token AES-256-GCM-ciphered under a key the page cannot export (in IndexedDB)
- `updateHistory()`: updates `window.location.hash` with an HMAC-signed intent
- Backend address: the page's own origin

### Android

```kotlin
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val actions = initializePlatform(BuildConfig.BASE_URL) { app.session.accessToken }

        val prefs = getSharedPreferences("wdc_session", MODE_PRIVATE)
        app = AndroidStoreApplication(AndroidKeystoreClientStorage(prefs), actions)  // its clientPersistentStore()
        ViewUpdateScheduler.initialize { app }
        app.launchNavigation { RootKeys(app).flip() }  // the network is awaited off this thread

        setContent {
            StoreTheme {
                StoreApp(app)
            }
        }
    }
}
```

- `ScheduledExecutor`: Android `Handler` + `Looper`
- Client storage: the session's in memory; the persistent one `AndroidKeystoreClientStorage` (`SharedPreferences`, each value encrypted with a key in the Android Keystore; its own secure view)
- `updateHistory()`: no-op
- Backend address: `BuildConfig.BASE_URL`, set at build time (`-PbaseUrl=<url>`, default `http://10.0.2.2:8080`)

### iOS

```kotlin
fun MainViewController(baseUrl: String): UIViewController {
    lateinit var app: IosStoreApplication
    val actions = initializePlatform(baseUrl) { app.session.accessToken }

    app = IosStoreApplication(actions)
    ViewUpdateScheduler.initialize { app }
    app.launchNavigation { RootKeys(app).flip() }  // the network is awaited off this thread

    return ComposeUIViewController {
        StoreTheme {
            StoreApp(app)
        }
    }
}
```

- `ScheduledExecutor`: `dispatch_async` / `dispatch_after` on the main queue
- Client storage: the session's in memory; the persistent one `IosKeychainClientStorage` (the Keychain; its own secure view)
- `updateHistory()`: no-op
- Backend address: the Swift host (`iosApp/StoreApp/ContentView.swift`) passes the `BACKEND_URL` of its launch environment, `http://localhost:8080` without it

### A session that ends

The server may stop renewing a session (it expired, or the user's sessions were ended: the role or the login changed, the user was removed). Every application holds its API session in the presentation (`UserSession`, `StoreApplication.session`), the same way on every platform:

- **renewed** — an action refused for its access token (`api.SESSION_EXPIRED`) renews the session and goes once more: the app's action runner does it, over the session it was given (`ApiSession.renew`, `UserSession.renew`; [ADR 0066](adr/0066-the-runner-renews-the-session.md)), and a renewal hands the user as they are now, name and roles, to the application, which takes them as its user (`UserSession.onRenewed`); the tokens live in memory, and only the persistent token is kept, in the secure view of the persistent client storage (`clientPersistentStore().secure()`, `StorageKeys.AUTH_TOKEN`), to resume the session on the next run;
- **lost** — when the server will not renew, the user, the session and the persistent token are forgotten and the application goes to the login (`StoreApplication.sessionLost`, a `launchNavigation` after the call that found it out), where `LoginScope.error` says that the session expired (`error.signin.sessionEnded`). The call that was refused shows no unexpected-error alert, and the saved cart (in the session's client storage, `clientSessionStore()`) stays for the same user to find after signing in.

No view takes part: the login view draws the message like any other of its scope.

---

## Deep-Linking and History (Web)

On the Web platform, Cube navigation is synchronized with the browser's `location.hash`, enabling deep-linking and the back/forward buttons.

```mermaid
sequenceDiagram
    participant User as User
    participant Browser as Browser
    participant App as StoreApplication
    participant Nav as CubeNavigation

    Note over App: Internal navigation
    App->>Nav: ProductKeys(app).flip() → steps RESTRICTED, HOME, PRODUCT
    Nav->>Nav: commit() → updateHistory()
    App->>App: publishParameters(intent)
    App->>App: signIntent(intentStr) → HMAC-SHA256
    App->>Browser: window.location.hash = "product?pr-id=42&sign=..."

    Note over User: Clicks "Back" in the browser
    Browser->>App: hashchange event
    App->>App: launchNavigation { safeGo(hash) }
    App->>App: verifyIntent(intentStr, signature) → OK
    App->>Nav: navigate from parsed intent
```

An address change runs as an action of the application (`launchNavigation`): it waits for the action in progress — a purchase waiting on the network — instead of navigating in the middle of it.

The HMAC signature ensures that manually tampered URLs are rejected: an address whose signature does not verify is replaced by the current one. The signing secret is:
- **Before login:** a fixed anonymous key
- **After login:** the user's secret, which the application reads from the server after the sign-in (`GET /api/session/intent-key`) and keeps in memory (`app.intentSignKey`); a reload resumes the session from the persistent token before the first navigation, so the address it opens is verified with the user's key

---

## Loading Pattern

With `safeCall` running off the UI thread, loading indicators come naturally:

```mermaid
stateDiagram-v2
    [*] --> Idle: Screen rendered
    Idle --> Loading: User clicks action
    Loading --> Idle: Response received
    Loading --> Error: Exception captured
    Error --> Idle: User corrects and retries

    state Idle {
        [*] --> FieldsEnabled
    }

    state Loading {
        [*] --> FieldsDisabled
        FieldsDisabled --> SpinnerOnButton
    }

    state Error {
        [*] --> ErrorMessage
    }
```

**In the presenter** (linear code; the body of the scope's `onEnter` event, bound in the constructor with `scope.onEnter.bind { userName, password -> onEnter(userName, password) }`; the view calls `scope.onEnter(userName, password)` with what the user typed, and the password is never kept in the scope):

```kotlin
private suspend fun onEnter(userName: String?, password: String) {
    scope.userName = userName
    if (userName.isNullOrBlank()) return alertUserOrPasswordNotRecognize()  // nobody named: the server is not asked
    scope.loading = true  // → UI shows spinner (the view is the scope's updater)

    try {
        val signedIn = app.session.signIn(userName = userName, password = password)
        scope.loading = false
        app.startSession(signedIn.user, signedIn.persistentToken)
        HomeKeys(app).flip()
    } catch (caught: ApiException) {
        scope.loading = false
        if (caught.error == SessionStructs.Error.INVALID_CREDENTIALS) {
            alertUserOrPasswordNotRecognize()  // scope.error = ScopeError(1, Message.errorSigninUnrecognized())
        } else {
            alertConnectionError(caught)  // scope.error = ScopeError(5, Message.errorConnection())
        }
    }
}
```

`error` is a `ScopeError` (a code and its message), and `error?.message` is a `Message` (a key and its arguments), not a text: the presenter does not know the user's language, and the view translates it with `LocalMessages.current.text(message)`.

Every notice reaches the screen this way — the presenter puts a `Message` in its scope (a dialog, through `app.dialogs`, in the root's) and the view draws it where the screen has room for it:

| Scope field | Drawn by | As |
|-------------|----------|----|
| `RootScope.errorMessage`, `RootScope.errorSeq` (unexpected errors) | `RootView` | a snackbar over the content when the count changes — one per error, the same message twice included; the view never writes to the scope ([ADR 0041](adr/0041-an-unexpected-error-is-a-counted-toast.md)) |
| `RootScope.dialog` (a `ConfirmScope` or an `AlertScope` of the framework's `Dialogs`: remove an item, sign out, change a price, prices changed at checkout) | `RootView`, with `ConfirmView` / `AlertView` from the catalog | a modal `AlertDialog` over the content, one at a time; its buttons run the scope's actions ([ADR 0052](adr/0052-a-presenter-asks-and-tells-through-the-applications-dialogs.md)) |
| `LoginScope.error` (wrong credentials, too many sign-ins, session expired…) | `LoginView` | a band in the login card, above the button |
| `CartScope.error` (empty cart, product gone, quantity limited…) | `CartView` | a band above the rows; the presenter clears it after 3 seconds |
| `HomeScope.error` (product or receipt code missing or not found) | `HomeView` | a band under the header bar, above the content |
| `ProductScope.error` (invalid quantity, product gone, a price that cannot be changed…) | `ProductView` | a band above the product's name |

The cart's "prices changed" notice (`error.cart.pricesChanged`) is a warning alert, and comes with the rows and the total already at the current prices: nothing was bought, and buying again confirms the new total ([ADR 0034](adr/0034-the-cart-buys-at-the-total-it-shows.md), [ADR 0052](adr/0052-a-presenter-asks-and-tells-through-the-applications-dialogs.md)). A quantity asked beyond the most a cart holds of one product (`CartManager.MAX_QUANTITY`, 9,999) is kept at it, and the cart says so (`error.cart.quantityAboveMaximum`) — also when it was the product screen that added it: that screen leaves for the cart, so it tells the cart through an attribute of the navigation (`CartKeys.quantityLimited`). The view does nothing special for either notice — it draws the rows, the total and the message of its scope, and the root draws the alert.

**In the view** (Compose reacts automatically):

```kotlin
Button(
    onClick = { safeCall { scope.onEnter() } },
    enabled = !loading,
) {
    if (loading) CircularProgressIndicator() else Text(messages.loginSignIn())
}
```

The presenter changes `scope.loading`; the scope tells the view that draws it (its updater, installed by `useScope`), and Compose recomposes. No callbacks in the presenter, no explicit bindings.

---

## Theme and Texts

`StoreTheme` (`theme/StoreTheme.kt`) wraps every entry point. It provides:

- **`LocalMessages`** — the UI texts in the platform's language, read once through `Locale.current` (a language without a catalog falls back to US English);
- **the color scheme**, built from the design tokens (`StoreTokens.Color`, module `:store-design`).

Views read `val messages = LocalMessages.current` and call its typed accessors (`messages.loginSignIn()`); a presenter's `Message` is translated with `messages.text(message)` (`i18n/LocalMessages.kt`). Spacing, corner radius and font size that sit on the scale come from `StoreTokens.Spacing`, `StoreTokens.Radius` and `StoreTokens.FontSize` (`StoreTokens.Spacing.Md.dp`); sizes off the scale stay literal.

Decisions: [ADR 0020 — design tokens](adr/0020-design-tokens.md) and [ADR 0021 — the UI texts in one catalog](adr/0021-ui-texts-in-one-catalog.md).
