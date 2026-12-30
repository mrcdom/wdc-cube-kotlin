# framework-commons

KMP library of shared utilities: codecs, logging, serialization, numeric types and date/time.

- `serialization` — a streaming JSON reader and writer of its own (`JsonStreamReader`, `JsonStreamWriter`, behind `JsonInputFactory`/`JsonOutputFactory`), with no reflection. Both hold to JSON: the reader refuses content after the document, half of a surrogate pair, a `\u` escape that is not four hex digits, a raw control character in a string and a whole number past `Long`'s range; the writer refuses NaN, infinity and half of a surrogate pair.
- `lang` — `CoerceUtils`: lenient conversions between the types a JSON value or a form field may come as. Narrowing a number (`asByte`, `asShort`, `asInteger`, `asLong`) refuses a fraction or a value out of the type's range instead of cutting it. `SortTerm<F>`: a term of a list's order, a field of an enum and a direction (`wire`: `NAME:desc`; `code`: `unitPrice:desc`; `ofWire`, `ofCode`; `asFieldsOf<Target>()` to another enum of the same names). `Coded`: an enum's constant as an address writes it, its name in lower camel case unless the enum gives its own (`codeOf`, `of`) ([ADR 0151](../../../docs/adr/0151-a-lists-order-is-typed-terms-from-the-address-to-the-criteria.md)).
- `log` — `Log`, a logging facade that works on every platform; on the JVM and Android, `Log.setFactory(Slf4jLogFactory())` sends it to SLF4J.
- `concurrent`, `util` — what `commonMain` lacks: `AtomicRef`, `concurrentMutableMapOf`, `ThreadLocalRef`, `ScheduledExecutor`, `ProgressSink` (where a long piece of work reports how far it got: `report`, `wanted`, `from(map)`, `none()`) and, on the JVM, `ThreadScheduledExecutor` (over a `ScheduledExecutorService`; `ofVirtualThreads(name)`, four virtual threads), the scheduler a server hands to its background work; `Defer`, a stack of clean-up actions that runs every one of them even when one fails.
- `storage` — `ClientStorage`, what an application keeps on the client's side, by key ([ADR 0056](../../../docs/adr/0056-what-the-application-keeps-on-the-client.md)): `get`, `set` (`null` removes), `remove`, `all` (what a remote host is given; nothing, by default) and `secure()`, the view for what must be ciphered at rest (the storage itself when it already is, or need not be). `InMemoryClientStorage` keeps its values in memory and is its own secure view. One per platform:
  - `BrowserClientStorage` (JS and wasmJs): `session(namespace)` over `sessionStorage`, `persistent(namespace)` over `localStorage`, both `suspend` factories, each key under the page's namespace. Its secure view keeps each value under `<namespace>sec.` as `Base64(IV ‖ ciphertext and tag)`, AES-256-GCM with a new IV per write, under a key made once per site and kept in IndexedDB as a key the page cannot export; without Web Crypto or IndexedDB, in memory only. The TypeScript bridge writes the same format.
  - `PreferencesClientStorage` (desktop JVM): a node of the user's `Preferences` (by default, that of the application class's package); its secure view AES-256-GCM-ciphers each value under a key kept in the same node.
  - `AndroidKeystoreClientStorage`: `SharedPreferences`, every value AES-256-GCM-encrypted under a key in the Android Keystore; its own secure view.
  - `IosKeychainClientStorage`: the Keychain (generic-password items of `service`, readable only on the device after its first unlock, left out of backups); its own secure view.

  In the views that cipher (the browser's, the desktop's and the Android one), a value that does not decipher reads as absent and is dropped.
- `codec` — `Base62`.

**Platforms:** JVM, Android, iOS, JS, wasmJs. Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-commons`.

**Main dependencies:** `kotlinx-datetime`, `bignum`, `Gson` (JVM and Android), `SLF4J` (JVM, compile-only), `kotlinx-coroutines` (JS and wasmJs, for the browser storages)
