# compose.desktop

**Desktop (JVM)** entry point. Opens a native window with Compose.

```bash
cd fontes && ./gradlew :view-compose-desktop:run
```

- **Backend address:** `http://localhost:8080`; another one with `-PbaseUrl=<url>` (it reaches the app as the system property `baseUrl`).
- **Language:** the JVM's default locale, which follows the system's; `-Duser.language=pt -Duser.country=BR` on the app's JVM gives Brazilian Portuguese (with the Gradle task, through the `JAVA_TOOL_OPTIONS` environment variable).
- **Session:** the API session lives in memory; the persistent token of the sign-in is kept in the user's `Preferences` (`PreferencesClientStorage`, the app's `clientPersistentStore()`), AES-256-GCM-ciphered by its secure view under a key kept in the same node, so the sign-in survives closing the app: the next run opens a new session with it. The saved cart lives in memory, with the app.

## Native device APIs

Since it runs on the JVM, the module has access to every Java/Kotlin API — including `javax.usb`, `jSerialComm` (serial ports), `java.awt` (clipboard, system tray, printing), `ProcessBuilder` (OS processes), etc. Use Kotlin Multiplatform's `expect`/`actual` mechanism or the service locator (`AtomicRef`) already used in the project's architecture to inject platform-specific implementations.

See the official documentation: [Use platform-specific APIs (Kotlin Multiplatform)](https://kotlinlang.org/docs/multiplatform/multiplatform-connect-to-apis.html)
