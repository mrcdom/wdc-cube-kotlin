# store-i18n

The WDC Store's UI texts, in every language, for every view technology: Compose, the native views (web, iOS, Android) and the two remote clients (Kotlin and TypeScript).

## The source

One folder per language under [`catalog/`](catalog/), each with flat JSON objects of key → text, merged into one catalog:

| File | What |
|---|---|
| `catalog/<language>/common.json` | the texts every technology shows |
| `catalog/<language>/kotlin.json` | the texts only the Kotlin views show |
| `catalog/<language>/landing.json` | the backend's landing page |

The languages are `en-US`, the default, and `pt-BR`. A key in two files of a language is refused. Keys are grouped by screen or area: `app.*`, `login.*`, `home.*`, `product.*`, `cart.*`, `receipt.*`, `quantity.*`, `dialog.*`, `alert.*` and `connection.*` (the remote clients' shell), `error.<screen>.*` (what the presenters report), `apiError.*` (an action's failure, by its code: `apiError.<subject>.<name>`, [ADR 0053](../../../docs/adr/0053-an-actions-failure-is-shown-by-the-text-of-its-code.md)), `format.*` (the language's formats), `landing.*` (the backend's landing page). Prices stay in dollars in every language.

A placeholder is `{name}`, shown as it is, or `{name,type}`, formatted by the view in the user's language ([ADR 0076](../../../docs/adr/0076-ui-texts-are-grouped-by-screen-and-their-arguments-are-typed.md)):

| Placeholder | The argument | Shown with |
|---|---|---|
| `{name}` | any value, as text | as it is |
| `{name,number}` | a number, travelling as a plain decimal (`1234.5`) | `format.groupSeparator`, `format.decimalSeparator` |
| `{name,date}` | a date, travelling as ISO (`2026-12-18`) | `format.date` (`MM/dd/yyyy` in en-US, `dd/MM/yyyy` in pt-BR) |
| `{name,datetime}` | an instant, travelling as ISO (`2026-12-18T13:40:00Z`) | `format.dateTime`, in the device's time zone |
| `{name,message}` | a message of its own, travelling nested | its text, in the same language |

A value that does not read as its type shows as it is.

A text may also hold a plural and a select, in the ICU form ([ADR 0134](../../../docs/adr/0134-the-generators-and-the-migrations-are-modules-of-the-framework-and-a-text-has-plural-and-select.md)):

- `{n, plural, =0 {No items} one {# item} other {# items}}` shows the branch of the exact number, else the branch of the number's plural category in the language, else `other`; `#` is the number, formatted as `{n,number}`.
- `{g, select, female {She} male {He} other {They}}` shows the branch named by the value, else `other`.

A branch holds text, placeholders and plurals and selects of its own, and `other` is required. The accessor and the factory take a `Number` for a plural and a `String` for a select.

## What is generated

`./gradlew :store-scripts:generateMessages` (from `fontes/`) runs `framework-codegen`'s `GenerateMessages` and writes, from the catalog:

| File | For |
|---|---|
| `src/commonMain/kotlin/br/com/wdc/store/i18n/Messages.kt` | the Kotlin runtime: `Messages` formats a text, `CatalogMessage`, `MessageArgs`, and `MessageCatalog`, a module's texts, which `Messages.add` takes at start (the Store has no module) |
| `src/commonMain/kotlin/br/com/wdc/store/i18n/StoreMessages.kt` | every Kotlin view: `Language` (`Language.of(tag)` the catalog's own tag or `null`, `Language.match(tag)` the catalog's language for any tag), `MessageKeys`, each language's texts (in blocks of 256 keys, each loaded the first time a key of it is asked), and one accessor per key on `Messages` (`messages.homeGreeting(name)`), with a parameter per placeholder, typed by it (`Number`, `LocalDate`, `Instant`, `CatalogMessage`) |
| `br.com.wdc.kt.store.presentation/…/presentation/i18n/StoreMessageFactories.kt` | the presenters: one factory of `Message` per key (`Message.errorSigninTooManySeconds(seconds)`), with a parameter per placeholder, typed by it, so a missing or misspelled argument, or one of another type, does not compile (`Message`'s constructor is internal to the presentation) |
| `remote.react.typescript/src/scripts/messages.ts`, `messages.pt-BR.ts` | the TypeScript remote client: the `Language` const object and type (`Language.PT_BR` is `'pt-BR'`), `LANGUAGES`, `DEFAULT_LANGUAGE`, `languageOf`, `Messages`, `MessageKey`, `CatalogMessage`, and the en-US texts; the pt-BR texts are in a file of their own, loaded by `loadLanguage(language)`, which the client awaits before it draws (`i18n.ts`) |

The Kotlin and the TypeScript `Messages` do the same formatting; the plural categories come from `Intl.PluralRules` in TypeScript and, in Kotlin, from the rules the generator writes into `StoreMessages.kt`. The generated files are committed. `StoreCodegenTest` (in `:store-scripts`) fails while a language misses a key, a key has other placeholders or types in another language, a placeholder has a type not known, two keys make the same Kotlin name (`a.bC` and `aB.c`), or the generated files do not match the catalog.

## Adding a text or a language

- **A text:** add the key to the same file of every language (`common.json` if every technology shows it, `kotlin.json` if only the Kotlin views do), run the task, commit the catalog and the generated files.
- **A language:** add `catalog/<tag>/` with every key (the test says which are missing), run the task, and commit the TypeScript file it adds beside `messages.ts` (`messages.<tag>.ts`). A language whose plural rules `framework-codegen`'s `PluralRules` lacks is refused: its CLDR rules go there first. `Language.match` (and `Messages.of`) picks it for the platforms' tags of that language (`pt-BR`, `pt_BR`, `pt`).

## Who translates

The presentation does not know the user's language. A presenter reports a `Message` (a key and its arguments: `br.com.wdc.store.presentation.i18n.Message`, made by its generated factory: `Message.errorSigninSessionEnded()`), and each view translates it with its own `Messages`. The language is the platform's: the browser's (`navigator.language`) on the web, including the remote clients, the device's on iOS and Android, and Compose's `Locale.current`. On the remote views the message travels as `{"key": …, "args": {…}}`, an argument being a text or a message of its own, and is translated in the browser.

On the remote views, an unexpected error on the host reaches the client as the root's `errorMessage`, a message like the others, shown as a toast. The bridges' own alert, for a page older than the host, takes its text from the application (`RemoteBridge.outdatedMessage`; the `outdatedMessage` option of `bridge.configure`), from `connection.outdatedPage`; so do the alerts for a page another took over (`connection.replacedPage`) and for a browser that cannot make the connection's key pair (`connection.insecurePage`).

Not in the catalog: **the causes of unexpected errors.** An exception's message comes from the code, so it is shown as it is, inside `error.unexpectedWithCause`; an action's failure is shown by its code's text instead (`apiError.*`).

The decisions are in [ADR 0021](../../../docs/adr/0021-ui-texts-in-one-catalog.md), [ADR 0022](../../../docs/adr/0022-remote-alerts-in-the-users-language.md) and [ADR 0076](../../../docs/adr/0076-ui-texts-are-grouped-by-screen-and-their-arguments-are-typed.md).
