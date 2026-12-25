# view-native

Views built with each **platform's native toolkit**, without abstraction frameworks such as Compose Multiplatform.

## Motivation

The main motivation for building native interfaces is to show that, using only each platform's native toolkit, you can build interfaces of the same quality as the versions built with declarative frameworks.

The cost is building with what the target platform offers — which may have no native reactive solution, or may lack some helpers that make assembling views easier. In return, the native versions **will always drain less battery** and **will stay aligned with the platform's evolution**, without depending on third-party updates.

## Subprojects

| Subproject | Platform | UI technology |
|---|---|---|
| [native.web/](native.web/) | Web (Kotlin/JS) | React + MUI through kotlin-wrappers |
| [native.android/](native.android/) | Android | Android Views (programmatic) |
| [native.ios/](native.ios/) | iOS | UIKit through Kotlin/Native |

## Common Architecture

The three subprojects share the same **presenters**, **domain** and **persistence** layers — only the view layer is platform-specific. The architecture follows the **Cube MVP** pattern:

```mermaid
graph TD
    subgraph common["Common Layer (KMP)"]
        domain["Domain"]
        persistence["Persistence"]
        presenters["Presenters"]
    end

    presenters -->|scopes| web["native.web<br/>React + MUI"]
    presenters -->|scopes| android["native.android<br/>Android Views"]
    presenters -->|scopes| ios["native.ios<br/>UIKit"]
```

### Cross-cutting Patterns

- **View catalog**: the framework knows only scopes; each platform keeps its own catalog (scope class → native view) — in the application on Android and iOS, in a `ScopeComponents` on the web — and owns its views; presenters never create views, and views take the scope (and, on Android and iOS, the application)
- **Slots**: a child view is shown through a slot — `ViewSlot` on Android and iOS, the memoized `RenderSlot` component on the web; the slot swaps the view on navigation. On Android and iOS a view whose scope left (the parent's drawing no longer asks for it) is released, in cascade; on the web React drops what unmounts
- **ListSlot** (Android, iOS): efficient list synchronization with view recycling (grow/shrink/update-in-place)
- **FlowLayout** (Android `FlowLayout`, iOS `FlowLayoutView`): responsive grid that redistributes children according to the available width
- **Dirty-flag coalescing**: each platform has a `ViewUpdateScheduler`; several `update()` calls are merged into a single repaint per flush, which first runs `app.commitComputedState()` once
- **Responsive layout**: breakpoints (web 518px, Android 480dp, iOS 700pt) detect the available width and switch between compact (mobile) and wide (tablet/desktop) layouts
- **Design tokens and texts**: each platform's theme takes its colors, spacing, radii and font sizes from [`:store-design`](../br.com.wdc.kt.store.design/), and its texts from [`:store-i18n`](../br.com.wdc.kt.store.i18n/), in the platform's language (Brazilian Portuguese or, for any other, US English)
- **Notices**: a presenter puts a `Message` (a key and its arguments) in its scope and the view translates and draws it — the root view shows an unexpected error over the content, and the dialog of `RootScope.dialog` (a confirmation or an alert of the framework's `Dialogs`, each platform's own view in its catalog) over it; the login and the cart show theirs in place (the cart's "quantity limited" notice with the row already at the most a cart holds of one product). The cart's "prices changed" notice is a warning alert of `RootScope.dialog`, with the rows and the total already at the current prices — see [ADR 0034](../../../docs/adr/0034-the-cart-buys-at-the-total-it-shows.md) and [ADR 0052](../../../docs/adr/0052-a-presenter-asks-and-tells-through-the-applications-dialogs.md).

### What every app does the same way

| | native.web | native.android | native.ios |
|---|---|---|---|
| **Backend address** | the page's origin | `BuildConfig.BASE_URL` (`-PbaseUrl`, default `http://10.0.2.2:8080`) | `BACKEND_URL` of the launch environment (default `http://localhost:8080`) |
| **Language** | `navigator.language` | `Locale.getDefault()` | the first of `NSLocale.preferredLanguages` |
| **Saved sign-in** (the persistent token) | `window.localStorage`, ciphered under a key the page cannot export (`BrowserClientStorage`) | `SharedPreferences`, encrypted with a key in the Android Keystore | the Keychain |
| **Address** | the hash, signed with HMAC; back and forward navigate | none | none |

The three sign in through the session's actions (`/api/auth/*`), so the backend must run with `security.jwt.secret` set; the API session lives in memory (`app.session`), and only its persistent token is saved, for the next run to open a new session with. Each entry point starts its first navigation with `StoreApplication.launchNavigation { RootKeys(app).flip() }` — in the presenters' scope, as an action of the application, without blocking the UI thread: the root view is mounted right away and repaints when the navigation arrives ([ADR 0029](../../../docs/adr/0029-a-failed-navigation-ends-before-what-follows-it.md)). When the server no longer renews the session, the application forgets the user and goes to the login, which says that the session expired; the saved cart stays for the same user.

## Screens (Native Web version as reference)

| Login | Home (Products + Purchases) |
|:---:|:---:|
| ![Login](screenshots/01-login.png) | ![Home](screenshots/02-home.png) |

| Product Details | Cart |
|:---:|:---:|
| ![Product Details](screenshots/03-product-details.png) | ![Cart](screenshots/04-cart.png) |

| Receipt |
|:---:|
| ![Receipt](screenshots/05-receipt.png) |

> The three platforms (Web, Android, iOS) produce visually equivalent screens, with small nuances due to the native toolkits available.

## References

- [Cube Architecture](../../../docs/architecture-cube.md) — navigation mechanism and lifecycle
- [Architecture overview](../../../docs/architecture.md) — project context
