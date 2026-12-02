# framework-commons

KMP library of shared utilities: codecs, logging, serialization, numeric types and date/time.

- `serialization` — a streaming JSON reader and writer of its own (`JsonStreamReader`, `JsonStreamWriter`, behind `JsonInputFactory`/`JsonOutputFactory`), with no reflection. Both hold to JSON: the reader refuses content after the document, half of a surrogate pair, a `\u` escape that is not four hex digits, a raw control character in a string and a whole number past `Long`'s range; the writer refuses NaN, infinity and half of a surrogate pair.
- `lang` — `CoerceUtils`: lenient conversions between the types a JSON value or a form field may come as. Narrowing a number (`asByte`, `asShort`, `asInteger`, `asLong`) refuses a fraction or a value out of the type's range instead of cutting it.
- `log` — `Log`, a logging facade that works on every platform; on the JVM and Android, `Log.setFactory(Slf4jLogFactory())` sends it to SLF4J.
- `concurrent`, `util` — what `commonMain` lacks: `AtomicRef`, `concurrentMutableMapOf`, `ThreadLocalRef`, `ScheduledExecutor`; `Defer`, a stack of clean-up actions that runs every one of them even when one fails.
- `storage` — `SessionStorage`, what an app keeps between runs. The persistent ones protect what they keep: `IosPersistentSessionStorage` in the Keychain, `AndroidPersistentSessionStorage` encrypted (AES-256-GCM) under a key in the Android Keystore.
- `codec` — `Base62`.

**Platforms:** JVM, Android, iOS, JS, wasmJs. Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-commons`.

**Main dependencies:** `kotlinx-datetime`, `bignum`, `Gson` (JVM and Android), `SLF4J` (JVM, compile-only)
