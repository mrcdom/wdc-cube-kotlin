# native.web

View implementation using **React + Material UI** through Kotlin/JS — no Compose Web, no Wasm.

## Architecture

### Views: function components of the scope

A view is a React function component of the scope it paints — no class, no object behind it, as in the TypeScript
version of the framework. It receives the scope in its props (never the presenter), becomes its updater with
`useScope`, and calls the scope's actions (`scope.onX(...)`) inside `safeCall`:

```kotlin
val ProductsPanelView = FC<ScopeProps<ProductsPanelScope>> { props ->
    val scope = useScope(props.scope)
    // JSX through Kotlin/JS wrappers
    Typography { +messages.homeProducts() }
    for (product in scope.products) {
        CardActionArea { onClick = { safeCall { scope.onOpenProduct(product.id) } } }
    }
}
```

`useScope(scope)` installs the component as the scope's updater (`scope.setUpdater`) as it starts rendering — before
it reads the scope, so no change is lost — and takes it back (`clearUpdater`) in the `finally` after `awaitCancellation()` in a
`useEffect` coroutine, which is cancelled when the component unmounts: the component's lifecycle is the view's, React drops what leaves the screen,
and nothing is released by hand. A scope has one updater, so one component draws a scope at a time (the Home draws
each panel in its compact *or* its wide layout, never both).

### Technology Stack

| Layer | Technology |
|--------|-----------|
| **Language** | Kotlin/JS (compiled to JavaScript) |
| **UI Library** | React 19 (through kotlin-wrappers) |
| **Component Library** | Material UI 5 (MUI) |
| **Bundler** | Webpack (through the Gradle plugin) |
| **Routing** | Hash-based (`#home`, `#product?pr-id=1`, signed with HMAC as in compose.web) through Cube navigation |

### Cube ↔ React Integration

The bridge between the Cube framework (imperative) and React (declarative) is the `ViewUpdateScheduler`:

1. A scope change calls its updater, the component that draws it (`useScope`) → it marks itself dirty
2. On the next animation frame (`window.requestAnimationFrame`), the scheduler flushes; a `safeCall` also flushes when its action ends
3. The flush first runs `app.commitComputedState()` once (every live presenter's), then bumps a state counter of each dirty component
4. React re-renders only those components

### Implementation Patterns

| Pattern | Description |
|--------|-----------|
| **RenderSlot** | Memoized component that draws the view of a child scope, from the catalog |
| **Responsive breakpoints** | `window.innerWidth` against 518px (`COMPACT_BREAKPOINT`, in `HomeView`) to switch between compact and wide layouts |
| **Hash routing** | `window.location.hash` kept in sync with Cube navigation (in `Main.kt`): the first navigation and every `hashchange` (back, forward, an edited address) run through `StoreApplication.launchNavigation`, as an action of the application — an address change waits for the action in progress instead of navigating in the middle of it. An address whose signature does not verify is replaced by the current one |
| **MUI theming** | Colors, styles and the MUI theme through constants (`StoreColors`, `StoreStyles`, `StoreTheme`); the colors come from the design tokens (`TokenColors.css(StoreTokens.Color…)`), and on-scale spacing, radius and font sizes from `StoreTokens` |
| **useScope** | Each view is its scope's updater while mounted, to repaint when it changes |

### Navigation and Slots

Parent views use the `RenderSlot` component. The parent scope holds the child's scope (`content`, and
`productsPanel`/`purchasesPanel` in Home), and the slot draws it with the component the catalog registers for its
class:

```kotlin
// In HomeView
RenderSlot { this.scope = scope.content }

// When the presenter navigates, the scope in the field changes
// and RenderSlot renders the new view automatically
```

The catalog (`ScopeComponents`, scope class → component) is `storeViews`, in `views/StoreViews.kt`; `Main.kt`
provides it around the root (`ScopeComponentsContext.Provider`) and draws the root scope in a slot.

`RenderSlot` is memoized: a parent repaint does not repaint the view in its slot. Cube views are independent of each
other — a view repaints itself when its own scope changes, and the slot repaints only when the parent puts a different
scope in it. The slot keys the component by the scope, so another scope in the same slot is a new component, with
fresh UI state. The cart draws each row (`CartScope.rows`) in a slot of its own, keyed where the list calls it
(`key = scopeKey(row)`), so changing a quantity repaints that row and the total, not the list.
`RenderSlotTest` (jsTest, Chrome headless) covers this.

### Event handlers and UI state

- Event handlers are lambdas in the component: `onClick = { safeCall { scope.onBuy() } }`. They read what they need
  from the scope, from component state or from an element ref when they run.
- UI state that belongs to the view (a quantity being chosen, the selected tab) is component state (`useState`),
  fresh for each scope the slot shows.
- Text fields are uncontrolled where the value is only needed on submit (login): `useRef` + `inputRef` +
  `defaultValue`, read when the handler runs, so typing repaints nothing.
- UI texts come from `messages` (`util/PageMessages.kt`, in `navigator.language`, US English when there is no
  catalog for it): typed accessors such as `messages.homeProducts()`, and `messages.show(message)` for a `Message` a
  presenter put in the scope. Dates follow the language (`formatDate`, `util/FormatUtils.kt`); prices stay in dollars.
- A listener on the window (the Home's resize) is added in a `useEffect` and removed in its `finally`, when the effect's coroutine is cancelled as the view unmounts.
- Notices are fields of the scopes: `RootView` shows `RootScope.errorMessage` (unexpected errors) as a snackbar at the top that closes by itself after 6 seconds over the content, once per error: the view shows one when `RootScope.errorSeq` changes (the same message twice is two toasts) and ignores the root drawn again for another reason; it never writes to the scope ([ADR 0041](../../../../docs/adr/0041-an-unexpected-error-is-a-counted-toast.md)), and the login and the cart show the message of their own `error` in place.
- Confirmations and alerts are a field of the root too: `RootView` draws `RootScope.dialog` over the content, through the catalog (`ConfirmView` and `AlertView`, in `views/DialogViews.kt`, for the framework's `ConfirmScope` and `AlertScope`). Each is a MUI `Dialog` (`role="dialog"`, `aria-modal`, labelled by its title and described by its message, the focus held inside): "No" (focused) and "Yes" for a confirmation, "OK" and an icon and colour for its severity for an alert. Escape or a click outside is "No" for a confirmation and closing for an alert; the dialog leaves when the presenter takes it away.

### Session

The API session lives in memory (`app.session`); only the persistent token of the sign-in is kept, in `window.localStorage` through the secure view of `BrowserClientStorage` (namespace `store.native-web:`; AES-256-GCM under a key the page cannot export, kept in IndexedDB): it survives a reload and a later visit. The saved cart is in `window.sessionStorage` and ends with the tab. `main()` reads both storages first (their factories suspend), then starts the app. `Main.kt` resumes the session with it (`app.resumeSession()`) before the first address is verified, so an address signed with the user's secret verifies: the application reads it after the sign-in or the resume (`GET /session/intent-key`) and keeps it in memory (`app.intentSignKey`). When the server no longer renews the session, the application forgets the user and goes to the login, which says that the session expired.

## How to build and run

```bash
cd fontes

# Development with hot reload (port 8083; /api and /image go to the backend on 8080)
./gradlew :view-native-web:jsBrowserDevelopmentRun --continuous

# Production build
./gradlew :view-native-web:jsBrowserDistribution
```

`./deploy.sh` (no options) builds the production bundle and copies it, with gzip copies of the JS and CSS, to
`fontes/work/deployment/native/`; the backend then serves it at `http://localhost:8080/native/`. Run it again whenever
the views or what they depend on change.

The app talks to the backend it was loaded from (the page's origin) and signs in through the session's actions (`/api/auth/*`): the backend must
run with `security.jwt.secret` set.

```bash
# Tests (Chrome headless): RenderSlotTest, FormatDateTest
./gradlew :view-native-web:jsTest
```

## File Structure

```
src/jsMain/kotlin/br/com/wdc/store/nativeui/web/
├── Main.kt                # Entry point — bootstrap, the catalog around the root, signed hash routing
├── bridge/
│   ├── RenderSlot.kt           # ScopeProps, the catalog (ScopeComponents), RenderSlot, useScope, safeCall
│   └── ViewUpdateScheduler.kt  # The paint cycle, once per animation frame
├── theme/
│   └── StoreTheme.kt      # Palette (StoreColors, from the design tokens), styles (StoreStyles) and the MUI theme
├── util/
│   ├── FormatUtils.kt     # Price and date formatting, image URLs
│   └── PageMessages.kt    # UI texts in navigator.language
├── views/
│   ├── StoreViews.kt            # The catalog: which component draws each scope
│   ├── RootView.kt              # App shell
│   ├── LoginView.kt             # Login screen
│   ├── HomeView.kt              # Responsive layout with panels/tabs
│   ├── ProductsPanelView.kt     # Product grid
│   ├── PurchasesPanelView.kt    # Paginated purchase list
│   ├── ProductView.kt           # Product detail
│   ├── CartView.kt              # Cart and its row view (CartItemView)
│   ├── DialogViews.kt           # Confirmations and alerts (ConfirmView, AlertView), over the root
│   └── ReceiptView.kt           # Purchase receipt

src/jsMain/resources/
├── index.html             # The page: the #app element and the bundle
├── context.html           # The client's description on the backend's landing page
└── styles.css

src/jsTest/kotlin/…/web/
├── bridge/RenderSlotTest.kt     # Slots and rows repaint on their own
└── util/FormatDateTest.kt
```
