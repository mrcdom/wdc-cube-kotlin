# iosApp

Native Xcode project that hosts the `StoreApp` framework produced by the `:view-compose-ios` module.

Generated with **XcodeGen** from `project.yml`.

## How to run

1. Open `StoreiOS.xcodeproj` in Xcode (after a change to `project.yml`: `xcodegen generate`)
2. Select the simulator (e.g. iPhone 17 Pro)
3. Run with ▶️ (Cmd+R)

The build phase compiles the Kotlin framework through Gradle automatically (`:view-compose-ios:linkDebugFrameworkIosSimulatorArm64`).

Or, from the terminal, `deploy.sh` in the module builds, installs and launches the app — see the [compose.ios README](../fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.view.compose/compose.ios/README.md), which also covers a real device.

The app talks to the backend at `http://localhost:8080` unless the `BACKEND_URL` environment variable says otherwise (`deploy.sh --backend-url` passes it to the simulator as `SIMCTL_CHILD_BACKEND_URL`).

## What is here

| File | Role |
|---|---|
| `project.yml` | The XcodeGen specification: the `StoreiOS` target (bundle id `br.com.wdc.store.ios`, iOS 18.0), the framework search path and the pre-build script |
| `StoreApp/StoreAppApp.swift` | The SwiftUI app: a `WindowGroup` showing `ContentView` |
| `StoreApp/ContentView.swift` | Wraps the Kotlin `MainViewController(baseUrl:)` in a `UIViewControllerRepresentable` |
| `StoreApp/Info.plist`, `StoreApp/Assets.xcassets` | App configuration and icon |
