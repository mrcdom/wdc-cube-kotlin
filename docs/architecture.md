# Project Architecture — Overview

## Contents

- [Introduction](#introduction)
- [Architectural Principles](#architectural-principles)
- [Architecture Layers](#architecture-layers)
- [Module Diagram](#module-diagram)
- [Multiplatform Strategy](#multiplatform-strategy)
- [Two View Modalities](#two-view-modalities)
  - [Local View — Compose Multiplatform](#local-view--compose-multiplatform)
  - [Remote View — React + WebSocket](#remote-view--react--websocket)
- [Presentation Layer](#presentation-layer)
- [Domain Layer](#domain-layer)
- [Persistence Layer](#persistence-layer)
- [Backend](#backend)
- [Compose Multiplatform Integration](#compose-multiplatform-integration)
- [Error Handling](#error-handling)
- [Per-Platform Initialization](#per-platform-initialization)
- [Complete Example: Login Flow](#complete-example-login-flow)
- [Detailed Documentation](#detailed-documentation)
- [Glossary](#glossary)

---

## Introduction

This project is a demo application (**WDC Store Demo**) built on the **Cube MVP** framework in **Kotlin Multiplatform**. Its goal is to show how a single presentation codebase can be shared across multiple platforms and distinct view technologies.

The architecture is centered on three fundamental decisions:

1. **State management with mutable objects** — the Cube framework keeps what each presenter shows in a mutable `Scope`, eliminating the ceremony of immutable copies and reducers
2. **Full decoupling between presentation and UI technology** — presenters are plain Kotlin classes with no dependency on a UI framework; the rendering technology is a project choice
3. **Transactional navigation** — `CubeNavigation` treats each screen transition as an atomic transaction with commit/rollback

---

## Architectural Principles

| Principle | Description |
|-----------|-----------|
| **Separation of concerns** | View renders, Presenter controls, Domain models, Persistence accesses data |
| **UI-agnostic presentation** | Presenters know nothing about Compose, React or any other UI technology |
| **Simple mutable state** | A presenter's scope is a plain object with mutable properties — no reducers, no events, no unidirectional flow |
| **Navigation as a transaction** | Each navigation creates/reuses/discards presenters atomically |
| **True multiplatform** | The same presentation code runs on JVM, Android, iOS and WebAssembly |
| **State serialization** | Each screen persists and restores its state via URL/parameters (deep-linking) |

---

## Architecture Layers

```mermaid
graph TB
    subgraph "View Layer"
        CV["Compose Multiplatform<br/>(local view)"]
        RV["React + MUI<br/>(remote view)"]
    end

    subgraph "Presentation Layer (Plain Kotlin)"
        LP[LoginPresenter]
        HP[HomePresenter]
        PP[ProductPresenter]
        LS[LoginScope]
        HS[HomeScope]
        PS[ProductScope]
    end

    subgraph "Domain Layer"
        SVC["Actions<br/>(StoreApi, :store-api)"]
        REPO[Repositories]
        MODEL[Domain Models]
    end

    subgraph "Infrastructure"
        HTTP[HTTP Transport]
        JSON[JSON Serialization]
        CRYPTO[Crypto Provider]
        DB["H2 or PostgreSQL"]
    end

    CV --> LP
    CV --> HP
    CV --> PP
    RV -.->|WebSocket| LP
    RV -.->|WebSocket| HP
    RV -.->|WebSocket| PP
    LP --> LS
    HP --> HS
    PP --> PS
    LP --> SVC
    HP --> SVC
    PP --> SVC
    SVC -->|client| HTTP
    SVC -->|server| REPO
    HTTP --> JSON
    HTTP --> CRYPTO
    REPO --> DB
```

---

## Module Diagram

```mermaid
graph TB
    subgraph "Per-Platform Executables"
        DESK[":view-compose-desktop<br/>(JVM)"]
        ANDR[":view-compose-android<br/>(Android)"]
        WEB[":view-compose-web<br/>(wasmJs)"]
        IOS[":view-compose-ios<br/>(iOS)"]
    end

    subgraph "Shared View"
        VC[":view-compose<br/>(Compose Multiplatform)"]
    end

    subgraph "Presentation"
        PRES[":store-presentation<br/>(Plain Kotlin)"]
    end

    subgraph "Domain"
        DOM[":store-domain<br/>(Models & Interfaces)"]
        PCLI[":store-api-client<br/>(HTTP client of the actions)"]
    end

    subgraph "Framework"
        CUBE[":framework-cube<br/>(MVP Core)"]
        COMM[":framework-commons<br/>(Utilities)"]
    end

    subgraph "Backend"
        BACK[":backend<br/>(Javalin Server)"]
    end

    DESK --> VC
    ANDR --> VC
    WEB --> VC
    IOS --> VC
    VC --> PRES
    PRES --> DOM
    PRES --> CUBE
    PCLI --> DOM
    PCLI --> COMM
    CUBE --> COMM
    DOM --> COMM
    BACK -.->|HTTP: actions| PCLI

    style DESK fill:#4a90d9,color:#fff
    style ANDR fill:#4a90d9,color:#fff
    style WEB fill:#4a90d9,color:#fff
    style IOS fill:#4a90d9,color:#fff
    style VC fill:#7cb342,color:#fff
    style PRES fill:#f9a825,color:#000
    style DOM fill:#ef6c00,color:#fff
    style PCLI fill:#ef6c00,color:#fff
    style CUBE fill:#ab47bc,color:#fff
    style COMM fill:#ab47bc,color:#fff
    style BACK fill:#78909c,color:#fff
```

| Module | Responsibility |
|--------|-----------------|
| `:framework-cube` | MVP engine — transactional navigation, presenter lifecycle, Places, Intent |
| `:framework-commons` | Shared utilities — logging, JSON, HTTP, crypto, schedulers |
| `:framework-api` | The actions' contract, shared by the server and its clients — `ActionContract` (method, route, parameters, answer, declared errors), `ApiException`, `ApiTiming`, the `JsonCodec`s (generated from each `@JsonRecord` structure by `:framework-api-processor`, KSP), `HttpActionRunner` over a `SessionTransport` (the token, its renewal and the headers of every call); and the sign-in's SCRAM (`Scram`, `ScramVerifier`, `CryptoProvider`) |
| `:framework-api-processor` | The symbol processors (KSP) that write, at compile time and from its constructor, the `JsonCodec` of each `@JsonRecord` structure of the actions and the JSON of each `@ScopeStruct` of the scopes: run once on a multiplatform module's common code, so every target compiles the same codecs |
| `:framework-api-server` | The server side of the actions — `ApiRegistry` (one implementation per contract, and the `ApiAuthenticator` that makes a token a caller), `ApiInvoker` (caller, transaction, errors), `LocalActionRunner`, and over HTTP `ApiDispatcher` (no web server of its own: the route, the copies of a write, the tasks) and `OpenApiWriter` (the document from the contracts) |
| `:framework-domain` | Data access contracts — repositories, criteria, projections, the transaction service, resource calls, the domain exceptions, the sign-in service (`AuthenticationService`, `SecurityContext`) |
| `:framework-persistence` | Transactions over JDBC — the transaction service (also across coroutines) |
| `:framework-jooq` | Criteria and projections translated to SQL by jOOQ (`JsonQuery`) |
| `:framework-rest` | The actions' dispatcher (`:framework-api-server`) on Javalin — its routes, the security headers, `Server-Timing`, CORS and the client's address |
| `:framework-codegen` | Generators of committed code, configured by the application — the remote views' contract, the UI texts (with plural and select), the design tokens, the OpenAPI document, the jOOQ schema — and the guard checks that keep them fresh |
| `:framework-migration` | Schema migrations over JDBC — each step run once and recorded in a log table |
| `:store-presentation` | Presenters and their scopes — pure presentation logic (no UI) |
| `:store-design` | The design tokens (colors, spacing, radii, type), the same for every view technology; generated from `tokens.json` |
| `:store-i18n` | The UI texts in every language (en-US, pt-BR), for every view technology; generated from `catalog/<language>/` |
| `:store-api` | The contracts of the presentation's actions (`StoreApi`), with the structures they answer; no entities, no repositories |
| `:store-api-impl` | What the server does for each action (`StoreApiImpls`), over the repositories of `:store-persistence` |
| `:store-domain` | Domain models, repository interfaces, security contracts |
| `:store-api-client` | The HTTP client of the actions (`StoreApiClient.connect`), with one transport per platform |
| `:store-persistence` | jOOQ implementation of the repositories (direct database access) |
| `:view-compose` | Shared Compose Multiplatform views |
| `:view-compose-desktop` | JVM Desktop entry point |
| `:view-compose-android` | Android entry point |
| `:view-compose-web` | wasmJs (WebAssembly) entry point |
| `:view-compose-ios` | iOS entry point (via Xcode) |
| `:view-native-web` | Native web views — React + MUI in Kotlin/JS (kotlin-wrappers), presenters in the browser |
| `:view-native-ios` | Native iOS views — UIKit built in code |
| `:view-native-android` | Native Android views — Android Views built in code |
| `:store-api-rest` | The WDC Store's HTTP API on Javalin (`StoreApiRoutes`): the actions through `:framework-rest`, and the Store's own route beside them, `/openapi.json` (whose `StoreApiDocs` names the image path) |
| `:framework-cube-remote-backend` | The remote Cube backend: sessions, one view per scope, the protocol, signed history; its Javalin routes are `:framework-cube-remote-backend-javalin` (clients: the Kotlin and TypeScript bridges) |
| `:framework-cube-remote-bridge` | The client side of the remote backend in Kotlin/JS, with no UI technology (the Kotlin counterpart of `wdc-cube-kotlin-remote-bridge`); its React bindings are `:framework-cube-remote-bridge-react` |
| `:view-remote-react-kotlin` | The remote view's client written in Kotlin (React + MUI through kotlin-wrappers), served at `/remote.react.kotlin/` |
| `:view-remote-host` | The WDC Store as a remote application over `:framework-cube-remote-backend` (its registry, its own routes, the React bundle) |
| `:view-remote-stress` | Load test of the remote view: virtual clients that speak the protocol to a running backend |
| `:backend` | Javalin server — HTTP API, the products' images (`ImageController`), the remote view's WebSocket, the web clients and the landing page, metrics and health checks, the mesh between instances; H2 or PostgreSQL |
| `:store-tests` | Integration tests — the repositories, the actions in process and over HTTP, the presenters' workflows, sessions and security; generated tests of hostile input and of injected faults; the mutation testing script |
| `:store-scripts` | Database creation (`DBCreate`), the Store's migrations, and `StoreCodegen`, the Store's configuration of the framework's generators (jOOQ schema, design tokens, UI texts, the remote views' contract) |

---

## Multiplatform Strategy

### Supported Platforms

```mermaid
graph TB
    subgraph "Shared Code (commonMain)"
        FW[Framework Cube + Commons]
        PRES[Presenters + Scopes]
        DOM[Domain Models + Action Contracts]
        VIEW[Compose Views]
    end

    subgraph "Platforms"
        JVM["Desktop (JVM)<br/>OkHttp, JCE"]
        AND["Android<br/>OkHttp, JCE"]
        WASM["Web (wasmJs)<br/>fetch, pure-Kotlin crypto"]
        IOSN["iOS (Native)<br/>NSURLSession, pure-Kotlin crypto"]
    end

    FW --> JVM
    FW --> AND
    FW --> WASM
    FW --> IOSN
    PRES --> JVM
    PRES --> AND
    PRES --> WASM
    PRES --> IOSN
    DOM --> JVM
    DOM --> AND
    DOM --> WASM
    DOM --> IOSN
    VIEW --> JVM
    VIEW --> AND
    VIEW --> WASM
    VIEW --> IOSN

    style FW fill:#ab47bc,color:#fff
    style PRES fill:#f9a825,color:#000
    style DOM fill:#ef6c00,color:#fff
    style VIEW fill:#7cb342,color:#fff
    style JVM fill:#4a90d9,color:#fff
    style AND fill:#4a90d9,color:#fff
    style WASM fill:#4a90d9,color:#fff
    style IOSN fill:#4a90d9,color:#fff
```

### Per-Platform Implementations

| Component          | JVM / Android                                   | wasmJs                                   | iOS                                   |
|--------------------|-------------------------------------------------|------------------------------------------|---------------------------------------|
| JSON               | Framework's pure-Kotlin reader/writer (`installCommon()`) | same                           | same                                  |
| HTTP               | `OkHttpTransport` (OkHttp, asynchronous call)   | `WasmHttpTransport` (`fetch`)            | `IosHttpTransport` (NSURLSession data task) |
| Crypto             | `JceCryptoProvider` (JCE)                       | `PortableCryptoProvider` (pure Kotlin MD5/SHA-256/HMAC) | `PortableCryptoProvider` (same) |
| Scheduler          | Swing `Timer` (desktop), `Handler` (Android)    | `setTimeout`                             | `dispatch_after` on the main queue    |
| ThreadLocalRef     | `java.lang.ThreadLocal`                         | Plain field                              | Plain field                           |

---

## Two View Modalities

The project demonstrates two distinct ways of implementing the view layer, both sharing the **same presentation layer**. What tells them apart is where the presenters run: with the views, on the client (a local view), or on the server (a remote view).

### Local View — Compose Multiplatform

Presenters run on the **client**. The Compose view renders the local presenter's `scope` directly. Communication with the backend goes through HTTP: the server's actions, each at its own route under `/api` (`GET /api/products/{productId}`, `POST /api/purchases`, …), the sign-in's included (`POST /api/auth/challenge`, `POST /api/auth/login`, …).

The **native views** are local views too, with the same presenters and the same HTTP client of the actions, drawn with each platform's own toolkit instead of Compose: React + MUI in Kotlin/JS (`:view-native-web`), UIKit (`:view-native-ios`) and Android Views (`:view-native-android`).

```mermaid
graph LR
    subgraph "Client (all platforms)"
        VIEW["Compose View"] --> PRES["Presenter"]
        PRES --> SCOPE["Scope"]
        PRES --> SVC["Actions<br/>→ HttpActionRunner"]
    end
    SVC -->|"HTTP: /api/…"| BACK["Backend"]
```

### Remote View — React + WebSocket

Presenters run on the **server**. The React client is responsible only for rendering. Every user interaction is sent to the server over WebSocket, and the server responds with the new scopes serialized as JSON. There are two such clients, speaking the same versioned protocol: one in TypeScript (at the backend's `/remote.react.typescript/`) and one in Kotlin/JS (`:view-remote-react-kotlin`, at `/remote.react.kotlin/`).

```mermaid
graph LR
    subgraph "Browser"
        REACT["React + MUI<br/>(pure rendering)"]
    end
    subgraph "Server"
        SKEL["Remote host"] --> PRES["Presenter"]
        PRES --> SCOPE["Scope"]
    end
    REACT <-->|WebSocket| SKEL
```

See [architecture-react.md](architecture-react.md) for full details of this modality.

---

## Presentation Layer

**Presenters** encapsulate all of a screen's business logic. They are plain Kotlin classes with no dependency on a UI framework (the login's, simplified: the real one also tells the user of an offline database, of too many failed sign-ins and of an expired session):

```kotlin
// the scope is given when the presenter is made; a field change repaints the view: no update() calls
class LoginPresenter(app: StoreApplication) : AbstractCubePresenter<StoreApplication, LoginScope>(app, LoginScope()) {

    init {
        // the init only binds: the event is declared by the scope, and bound once and guarded (an unhandled failure
        // goes to onActionFailure, by default the application's unexpected-error alert)
        scope.onEnter.bind { userName, password -> onEnter(userName, password) }
    }

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        // read on every call: a reused presenter goes where its parent puts it now
        LoginKeys(app, intent).showInParent(scope) // the presenter shows its scope; it never creates a view
        return true
    }

    // the password is the event's argument: no scope ever holds it
    private suspend fun onEnter(userName: String?, password: String) {
        scope.userName = userName
        // nobody named: refused here, the server is not asked; a code and a key, which the view translates
        if (userName.isNullOrBlank()) return run { scope.error = ScopeError(1, Message.errorSigninUnrecognized()) }
        scope.loading = true

        // the sign-in: the session's actions (SCRAM-SHA-256); the answer carries who the user is
        val signedIn = try {
            app.session.signIn(userName = userName, password = password)
        } catch (refused: ApiException) {
            scope.loading = false
            // a wrong user or password is a refusal with its code
            if (refused.error == SessionStructs.Error.INVALID_CREDENTIALS) scope.error = ScopeError(1, Message.errorSigninUnrecognized())
            return
        }
        scope.loading = false
        app.startSession(signedIn.user, signedIn.persistentToken) // the user; the persistent token, kept between runs
        HomeKeys(app).flip()
    }
}
```

The **scope** is what a presenter shows: a simple mutable object holding the data its view paints, and the events the view fires. Its fields are observed: assigning one a different value asks for a repaint; it also writes itself as JSON for the remote view, field by field, with no code per scope ([details](architecture-cube.md#scope)):

```kotlin
class LoginScope : Scope() {
    var userName: String? by prop(null)
    var error: ScopeError<Message>? by prop(null) // the code and a key with its arguments; the view translates it
    var loading: Boolean by prop(false)

    /** Signs in: a remote view sends the password ciphered with its connection's key, and the application deciphers it. */
    val onEnter = eventOf2(1, FormParam.asString("p.userName"), FormParam.ciphered("p.password"))
}
```

The view calls the event with what the user typed, inside its own launch: `safeCall { scope.onEnter(userName, password) }`. A piece of the screen without navigation of its own — the Home's products and purchases panels, each cart row — is a **segment**: a smaller scope in a field of the owner's, with a view of its own and no presenter ([details](architecture-cube.md#segments)).

Hierarchical navigation is done through **Places** and **CubeNavigation**. Each route is a sequence of steps. `ROOT` (`RootKeys.PLACE`, the place `public`) is a presenter like the others, `RootPresenter`, and the first step of every navigation (a navigation to the root alone goes on to the restricted area). The first level holds two **guard places**: `OPEN` (`OpenPresenter`) and `RESTRICTED` (`RestrictedPresenter`), with no scope and no view. `RESTRICTED` sends a user without a subject to `OPEN`; `OPEN` sends a signed-in user to `RESTRICTED`; each, as the deepest step, goes on to its area's screen (the home, the login). The screens' addresses are still `login`, `home`, …:

| Route                     | Steps                            |
|---------------------------|----------------------------------|
| Login                     | `ROOT → OPEN → LOGIN`                   |
| Home (product list)       | `ROOT → RESTRICTED → HOME`              |
| Product detail            | `ROOT → RESTRICTED → HOME → PRODUCT`    |
| Cart                      | `ROOT → RESTRICTED → HOME → CART`       |
| Purchase receipt          | `ROOT → RESTRICTED → HOME → RECEIPT`    |

```mermaid
graph TD
    ROOT --> OPEN
    ROOT --> RESTRICTED
    OPEN --> LOGIN
    RESTRICTED --> HOME
    HOME --> CART
    HOME --> PRODUCT
    HOME --> RECEIPT

    style ROOT fill:#4a90d9,color:#fff
    style OPEN fill:#9e9e9e,color:#fff
    style RESTRICTED fill:#9e9e9e,color:#fff
    style LOGIN fill:#7cb342,color:#fff
    style HOME fill:#7cb342,color:#fff
    style CART fill:#f9a825,color:#000
    style PRODUCT fill:#f9a825,color:#000
    style RECEIPT fill:#f9a825,color:#000
```

The mechanism that connects parent and child presenters uses **ScopeSlots** — functional callbacks that fully decouple the parent from the child. The child hands its scope to the parent, which keeps it in a field of its own scope; the parent's view draws that scope with the view its layer registered for it:

```mermaid
sequenceDiagram
    participant Root as RootPresenter
    participant Intent as CubeIntent
    participant Home as HomePresenter
    participant RootView as RootView

    Note over Root: applyParameters(deepest=false)
    Root->>Intent: withParentSlot(contentSlot) (RootKeys)

    Note over Intent: RestrictedPresenter (the guard) passes the slot through untouched
    Note over Home: applyParameters(deepest=true)
    Home->>Intent: showInParent(scope) (HomeKeys)
    Intent-->>Home: contentSlot
    Home->>Root: contentSlot.setScope(homeScope)
    Root->>Root: scope.content = homeScope (the application's rootScope)
    Note over RootView: Recomposes: RenderSlot(scope.content) draws HomeView
```

For full details of the transactional navigation mechanism (commit, rollback, interruption, presenter migration), see [architecture-cube.md](architecture-cube.md).

---

## Domain Layer

The domain layer contains:

- **Models** — business entities (`Product`, `Purchase`, `Subject`, etc.)
- **Repository interfaces** — contracts with search criteria (Query Object Pattern)

Models and interfaces are shared across all platforms (`commonMain`); the repositories are implemented only on the server, on jOOQ, and are not served over HTTP ([ADR 0047](adr/0047-the-repositories-are-not-served-over-http.md)).

The presentation never reaches the repositories: it runs the server's **actions** on `StoreApplication.actions`, each presenter the ones it needs (`app.actions.run(ProductListQuery())`; the cart buys through `CartManager.commit(app.actions)`). The actions are declared in `:store-api`, apart from the domain: each is a class with its contract as companion (`framework-api`), which says its method, its route under `/api`, its parameters, its answer and the errors it declares. The Store declares fifteen (`StoreApi.ALL`) — `ProductListQuery` (`GET /products`), `ProductQuery` (`GET /products/{productId}`), `ProductPricesQuery` (`GET /products/prices`), `ProductPriceUpdate` (`PUT /products/{productId}/price`, for the roles `ADMIN` and `MANAGER`), `ProductImageUpdate` (`PUT /products/{productId}/image`, for the same roles, followed as a task), `PurchasesPageQuery` (`GET /purchases`), `ReceiptQuery` (`GET /purchases/{purchaseId}/receipt`) and `PurchaseCreate` (`POST /purchases`, in one transaction), and the session's: `SignInChallenge` (`POST /auth/challenge`), `SignIn` (`POST /auth/login`), `SessionResume` (`POST /auth/resume`), `SessionRenew` (`POST /auth/refresh`) and `SignOut` (`POST /auth/logout`), all public, `SessionQuery` (`GET /session`) and the Store's `IntentKeyQuery` (`GET /session/intent-key`) — answer structures of their own (`ProductItem`, `Receipt`, …), never entities, and always for the caller: the user comes from the session or the token, never from the request. An action that only some roles may run names them in its contract and checks them first (`requireRole`): the caller (`ApiContext.user`, the session's `SecurityContext`) carries the session's roles, and a screen offers it only to whoever holds one ([ADR 0048](adr/0048-an-action-for-some-roles-declares-and-checks-them.md)). A product's image is not an action: every view loads it from `GET /image/product/{productId}.png`. Every app holds an API session (`UserSession`, `StoreApplication.session`), whose access token each action that is not public carries, and which renews it once when an action is refused for it ([ADR 0046](adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)). A failure is an `ApiException` with a `subject.NAME` code (`purchase.INVALID_ITEM`). The server does them in `StoreApiImpls` (`:store-api-impl`); inside it (the remote views) through a `LocalActionRunner`, from a client over HTTP through an `HttpActionRunner`. See [ADR 0043](adr/0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md), [ADR 0044](adr/0044-the-store-calls-actions.md), [ADR 0045](adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md) and the [framework-api README](../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.api/README.md).

See [architecture-persistence.md](architecture-persistence.md) for details of the criteria-based repository pattern.

---

## Persistence Layer

| Module | Where | Use |
|---------------|--------|-----|
| `:store-persistence` | Backend | The repositories on jOOQ — direct database access (H2 or PostgreSQL); each query, criteria and projection, becomes a single SQL query with bind parameters |
| `:store-api-impl` | Backend | What the server does for each action, over the repositories, for the caller |
| `:store-api-rest` | Backend | The actions over HTTP, each at its own route under `/api`, and the API's document |
| `:store-api-client` | Local views (Compose, native) | Calls the actions over HTTP (`HttpActionRunner`); the remote views run them in process (`LocalActionRunner`) |

---

## Backend

HTTP server based on **Javalin** (Java 21) with:

- **HTTP API** — the presentation's actions (each at its own route under `/api`: `/api/products…`, `/api/purchases…`), the products' images (`/image/product/{productId}.png`); the sign-in is made of actions too (`/api/auth/…`). The tokens are signed with `security.jwt.secret`, or, without it, with the key the work directory keeps (`config/jwt.secret`, made on the first start; [ADR 0067](adr/0067-a-work-directory-keeps-its-own-key.md))
- **Calls carried out once** — every write carries an `X-Request-Id`, and a write sent again, public or not, gets the first one's answer ([ADR 0024](adr/0024-a-call-is-carried-out-once.md), [architecture-persistence.md](architecture-persistence.md))
- **WebSocket** — support for the remote view modality (React), and the web clients themselves: the landing page at `/`, which lists the deployed contexts, and each deployed client under its context (the folders of `deployment/`, the TypeScript remote client's `remote.react.typescript` among them)
- **Database** — embedded H2 (or PostgreSQL) with versioned migrations
- **JWT** — authentication with access token + refresh token, sessions persisted in the database; a persistent token (30 days; random, not a JWT, kept by the server only as its SHA-256 in `EN_PERSISTENT_LOGIN`) opens a new session on the app's next run
- **Authorization by action** — each action's implementation reads and writes only the caller's data ([security architecture](security-architecture.md))
- **Observability** — `/health/live`, `/health/ready`, and `/metrics` in Prometheus format behind `management.token` ([ADR 0019](adr/0019-metrics-and-health.md))
- **Several instances** — the instances' mesh (`cluster.peers`) spreads the sessions that end and the users whose sessions were ended (their remote views are signed out too — [ADR 0036](adr/0036-a-remote-view-follows-its-user.md)); login nonces and failures live in the database ([running several instances](running-several-instances.md))

---

## Compose Multiplatform Integration

A Compose view is a **function of its scope** (`@Composable fun CartView(scope: CartScope)`), with no object behind it. A small bridge solves the rest:

- **Recomposition and lifecycle** — `useScope(scope)` installs the view as its scope's updater as it starts drawing and takes it back when it leaves the composition; a change marks the view dirty and the paint cycle (once per cycle, after `app.commitComputedState()`) recomposes it. No view is released by hand
- **Threading** — `safeCall` dispatches presenter actions to a coroutine with `limitedParallelism(1)`, keeping the UI thread free and guaranteeing serial execution
- **Hierarchical composition** — `RenderSlot(scope)` draws the view of a child scope inside a parent view, with no type coupling

The **view catalog** (`storeViews`: scope class → composable) is provided by `StoreApp(app)`, which every Compose entry point shows; presenters never create views, and the framework knows only scopes.

See [architecture-cube-compose.md](architecture-cube-compose.md) for full details: `useScope`, the paint cycle, safeCall, RenderSlot, the view catalog, per-platform initialization, deep-linking and the loading pattern.

---

## Error Handling

### Exception Hierarchy

```mermaid
graph TB
    EX[RuntimeException]
    EX --> AE[ApiException<br/>An action's failure, by its code]
    AE --> C1[api.SESSION_EXPIRED · api.UNAVAILABLE<br/>api.TOO_MANY_REQUESTS · purchase.INVALID_ITEM …]
    EX --> PNF[ProductNotFoundException<br/>Product not found]
    EX --> PUNF[PurchaseNotFoundException<br/>Purchase not found]

    style AE fill:#ef5350,color:#fff
    style C1 fill:#ffa726,color:#000
    style PNF fill:#ffa726,color:#000
    style PUNF fill:#ffa726,color:#000
```

A presenter reads an action's failure by its code, `caught.error == Api.Error.UNAVAILABLE` ([ADR 0099](adr/0099-a-presenter-reads-an-actions-failure-by-its-code.md)). Only a product or a purchase that does not exist is the presentation's own exception, the one a navigation fails with. The domain's exceptions (`OfflineException`, `TooManyRequestsException`) are the server's: its invoker turns them into these codes, and refuses an action called without the caller it needs with `api.SESSION_EXPIRED`.

### Handling Strategy

Errors are handled at **two levels**:

1. **In the Presenter** — expected errors (failed login, database offline) are handled with friendly messages in the presenter's scope
2. **In the action's guard** — every action bound with `action { … }` / `actionOf { … }` catches what its body did not handle and hands it to `StoreApplication.alertUnexpectedError()`, which sets the root scope's `errorMessage` to the text of its code for an action's failure (`ApiErrorMessages`, [ADR 0053](adr/0053-an-actions-failure-is-shown-by-the-text-of-its-code.md)), else to `Message.errorUnexpectedWithCause(cause = …)` (`error.unexpected` when the cause has no message) — the view shows it in the user's language — and logs the stack trace; then it republishes the address (`app.updateHistory()`). The view's `safeCall` keeps a last `catch` for failures of the view's own code

What a **remote client** gets wrong is neither: a message outside the protocol, an event code no action is bound to, a form value that does not convert or decipher are discarded by the remote host with a warning in its log, and the user sees no alert ([ADR 0026](adr/0026-what-a-remote-client-gets-wrong-is-discarded.md)). A navigation that fails is undone — the scope fields it changed given back, no presenter applied again — before whatever was asked for after it runs ([ADR 0040](adr/0040-a-failed-navigation-is-undone-not-walked-back.md), [ADR 0029](adr/0029-a-failed-navigation-ends-before-what-follows-it.md)).

```kotlin
// Level 1: Specific handling in the Presenter (the body bound by scope.onBuy.bind { onBuy() }; simplified:
// the real one first reads the prices again and buys only at the total on the screen — ADR 0034)
private suspend fun onBuy() {
    try {
        val purchaseId = cart.commit(app.subject!!)
        ReceiptKeys(app).apply { this.purchaseId = purchaseId }.flip()
    } catch (caught: ApiException) {
        when (caught.error) {
            PurchaseStructs.Error.INVALID_ITEM -> scope.error = ScopeError(1, Message.errorCartQuantityBelowOne())
            Api.Error.UNAVAILABLE -> scope.error = ScopeError(4, Message.errorDatabaseOffline())
            else -> throw caught
        }
    }
}

// Level 2: the guard of every action (AbstractPresenter); runAction makes the application's actions run one at a time
private suspend fun guard(block: suspend () -> Unit) = app.runAction {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onActionFailure(e) // app.alertUnexpectedError(log, "Unexpected error", e)
    } finally {
        app.updateHistory()
    }
}
```

---

## Per-Platform Initialization

Each platform has an entry point that:

1. **Configures** platform-specific **dependencies** (JSON, HTTP, Crypto, Scheduler)
2. **Creates the application** and hands it to the paint cycle (`ViewUpdateScheduler.initialize { app }`)
3. Triggers the initial navigation, in the presenters' scope (`app.launchNavigation { RootKeys(app).flip() }`): the network is waited for without blocking the UI thread
4. **Renders** using Compose (`StoreApp(app)`)

```mermaid
sequenceDiagram
    participant Main as Entry Point
    participant Platform as Platform Config
    participant App as StoreApplication
    participant Keys as RootKeys
    participant Root as RootPresenter
    participant Rs as RestrictedPresenter
    participant Op as OpenPresenter
    participant Compose as Compose Runtime

    Main->>Platform: initializePlatform(baseUrl)
    Note over Platform: JSON, HTTP, Crypto,<br/>Scheduler

    Main->>App: create StoreApplication()
    Main->>App: ViewUpdateScheduler.initialize { app }
    Main->>Keys: app.launchNavigation { RootKeys(app).flip() }
    Keys->>App: app.flip(RootKeys.PLACE, intent) — the root alone
    App->>Root: applyParameters(init=true, deepest=true):<br/>resumes the session (persistent token, once per run)
    Root->>Rs: RestrictedKeys(app, intent).flip() (redirect)
    Rs->>Rs: Checks subject
    Rs->>Keys: HomeKeys(app, intent).flip() when there is one
    Rs->>Op: OpenKeys(app, intent).flip() when there is none
    Op->>Keys: LoginKeys(app, intent).flip() (deepest step)

    Main->>Compose: StoreApp(app)
    Compose->>App: RenderSlot(app.rootScope) → RootView
```

---

## Complete Example: Login Flow

The diagram below shows the complete flow from the click on the "Sign in" button to the display of Home with the products:

```mermaid
sequenceDiagram
    actor User as User
    participant LV as LoginView
    participant SC as safeCall
    participant LP as LoginPresenter
    participant LS as UserSession
    participant API as Backend API
    participant Keys as HomeKeys
    participant Nav as CubeNavigation
    participant HP as HomePresenter
    participant HV as HomeView

    User->>LV: Clicks Sign in
    LV->>SC: safeCall - scope.onEnter()
    Note over LV: UI thread released

    SC->>LP: onEnter → onEnter() on background thread (guarded)
    LP->>LP: scope.loading = true (the scope asks for the repaint)
    Note over LV: Recomposes: spinner + disabled fields

    LP->>LS: app.session.signIn(admin, ***)
    LS->>API: POST /api/auth/challenge, POST /api/auth/login (SCRAM-SHA-256)
    API-->>LS: SignedIn: user (id, name, roles) + tokens + server signature (checked)
    LS-->>LP: SignedIn

    LP->>LP: app.startSession(signedIn.user, signedIn.persistentToken): the subject, the persistent token

    LP->>Keys: HomeKeys(app).flip()
    Keys->>Nav: app.flip(HOME): steps ROOT, RESTRICTED, HOME (its path)

    Nav->>Nav: RootPresenter — offers the content slot
    Nav->>Nav: RestrictedPresenter — there is a subject: goes on
    Nav->>HP: applyParameters(init=true, deepest=true)
    Note over HP: Creates CartManager; its panels are segments of HomeScope.<br/>Starts the products' load (a Delivery: actions.run(ProductListQuery()) → GET /api/products),<br/>which runs off the turn once the navigation is accepted
    HP->>HP: Hands its scope to the Root slot

    Nav->>Nav: release LoginPresenter, then OpenPresenter
    Nav->>Nav: updateHistory()
    Nav->>HP: afterCommit: the products' call starts, off the turn
    Note over HV: Next paint: app.commitComputedState(),<br/>then RenderSlot(HomeScope) draws HomeView<br/>(the products panel shows that they are loading)

    HP->>HP: The answer, in a turn of its own: products.products = …
    Note over HV: Compose recomposes:<br/>renders Home with products
    HV->>User: Shows main screen
```

---

## Detailed Documentation

| Document | Content |
|-----------|----------|
| [architecture-cube.md](architecture-cube.md) | Cube framework — transactional navigation mechanism, presenter lifecycle, interruption and migration, commit/rollback, guarantees |
| [architecture-cube-compose.md](architecture-cube-compose.md) | Cube + Compose integration — views as functions of the scope, useScope, the paint cycle, safeCall, RenderSlot, the view catalog, per-platform initialization |
| [architecture-react.md](architecture-react.md) | Remote view modality — React + WebSocket, the remote host, scope synchronization, security |
| [architecture-persistence.md](architecture-persistence.md) | Persistence layer — repositories, criteria, projection, transactions, the HTTP API |
| [security-architecture.md](security-architecture.md) | Security — trust boundaries, authentication, authorization of the actions, limitations |
| [running-several-instances.md](running-several-instances.md) | Several backend instances — what each keeps in memory, the mesh, affinity, the Docker compose setup |
| [adr/](adr/README.md) | Architecture decision records — why things are the way they are |

---

## Glossary

| Term                 | Definition |
|----------------------|-----------|
| **Place**            | Navigation destination with id, name and presenter factory; declared by the keys class of the place (`CubePlace`, child of the place of the keys it extends) |
| **CubeIntent**       | Container of parameters (serializable) and attributes (ephemeral) for a navigation transaction |
| **ScopeSlot**        | Functional callback through which a child presenter hands its scope to the parent |
| **Action**           | An entry point of a presenter kept in a field of its scope (`Action`, `ActionOf`, `ActionOf2`, `ActionOf3`), bound with a guard and, for remote views, an event code |
| **Segment**          | A smaller scope that the owner creates and keeps in a field of its scope (a panel, a list row), with its own view and no presenter |
| **Presenter**        | Controller that encapsulates a screen's presentation logic (plain Kotlin, no UI dependency) |
| **Scope**            | What a presenter shows: a mutable object with the data its view paints, with one updater installed by whatever draws it (a change repaints that view), and serializable to JSON; the framework knows no views — each rendering technology keeps and releases its own |
| **Own state**        | What a presenter keeps for itself and no view reads, a property of its own by `state(initial)`: undone with a failed navigation, and sent to no client |
| **useScope**         | The hook of Compose and the native web that makes a view its scope's updater while it is on screen |
| **safeCall**         | Serialized asynchronous dispatch (limitedParallelism=1) of the scope's actions from the view |
| **CubeNavigation**   | Atomic navigation transaction with commit, rollback and support for interruptions |
| **CubeApplication**  | Global container of active presenters and entry point for navigation |
| **Remote host**      | The application on the server that runs the presenters for a browser (`:view-remote-host` over `:framework-cube-remote-backend`) and writes each view's scope over the WebSocket |
