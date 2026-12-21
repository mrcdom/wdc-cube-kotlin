# view-compose

Shared UI in **Compose Multiplatform** with Material 3. Holds all the screens and common components, consumed by the platform modules.

**Platforms:** JVM, Android, iOS, wasmJs

See the [Cube + Compose architecture](../../../docs/architecture-cube-compose.md) for details on the integration (views as functions of the scope, `useScope`, the paint cycle, safeCall, slots, the view catalog, per-platform startup) and the [architecture overview](../../../docs/architecture.md) for the project context.

## Platform Subprojects

- [compose.web/](compose.web/) — Web entry point (wasmJs/browser)
- [compose.ios/](compose.ios/) — iOS entry point (native framework)
- [compose.android/](compose.android/) — Android entry point (app)
- [compose.desktop/](compose.desktop/) — Desktop entry point (JVM)

## How to run

```bash
cd fontes

# Desktop
./gradlew :view-compose-desktop:run

# Web (port 8082)
./gradlew :view-compose-web:wasmJsBrowserDevelopmentRun

# Android
./gradlew :view-compose-android:assembleDebug

# iOS (through Xcode)
./gradlew :view-compose-ios:linkDebugFrameworkIosSimulatorArm64
```

Each app needs the backend running (`./gradlew :backend:run`, port 8080) with `security.jwt.secret` set: the Compose apps sign in through the session's actions (`/api/auth/*`). How each one is pointed at another backend address is in its own README. The web, Android and iOS subprojects have a `deploy.sh` that builds and publishes or installs the app.

## What the module holds

```
src/commonMain/kotlin/br/com/wdc/store/view/compose/
├── bridge/       # ScopeComposables (the catalog), RenderSlot, useScope, safeCall, ViewUpdateScheduler (the paint cycle)
├── views/        # StoreViews.kt (storeViews, StoreApp) and one composable per scope; DialogViews.kt draws the framework's ConfirmScope and AlertScope
├── components/   # AsyncImage (expect/actual per platform), StoreLogo, VerticalScrollbar
├── i18n/         # LocalMessages: the UI texts in the platform's language
├── theme/        # StoreTheme: the color scheme from the design tokens, and LocalMessages
└── util/         # Price and date formatting (the platform parts, and the backend address for images, in each platform's source set)
```

`RootView` draws `RootScope.dialog` over the content: a confirmation (`ConfirmView`: "No" and "Yes") or an alert (`AlertView`: an icon and colour for its severity, and "OK") as a Material 3 `AlertDialog`. Its title is the scope's, or the default text of its kind. Closing it any other way (Escape, a click outside, the back button) is "No" for a confirmation and closing for an alert; the dialog leaves when the presenter takes it away.

The texts come from [`:store-i18n`](../br.com.wdc.kt.store.i18n/) in the language of `Locale.current` (US English when there is no catalog for it), and colors, spacing, radii and font sizes from [`:store-design`](../br.com.wdc.kt.store.design/).

## Tests

```bash
cd fontes && ./gradlew :view-compose:jvmTest
```

They run on the desktop target, without a window: `RecompositionTest` (a view repaints only when its own scope changes; slots and rows keep their views), `DesktopLanguageTest` (the views under pt-BR, en-US and a language without a catalog) and `FormatDateTest`.

## Screens (Compose Web at phone width; Android and iOS draw the same screens)

| Login | Products |
|:---:|:---:|
| ![Login](screenshots/01-login.png) | ![Products](screenshots/02-products.png) |

| Product Details | Purchases |
|:---:|:---:|
| ![Product Details](screenshots/03-product-details.png) | ![Purchases](screenshots/04-purchases.png) |

| Cart | Receipt |
|:---:|:---:|
| ![Cart](screenshots/05-cart.png) | ![Receipt](screenshots/06-receipt.png) |
