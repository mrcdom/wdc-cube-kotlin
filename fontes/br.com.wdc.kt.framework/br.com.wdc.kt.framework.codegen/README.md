# framework-codegen — the generators of committed code

`io.github.mrcdom.wdc.kt:framework-codegen` (JVM) writes the code an application commits and keeps it fresh: the remote views' contract, the UI texts, the design tokens, the API document and the jOOQ schema ([ADR 0134](../../../docs/adr/0134-the-generators-and-the-migrations-are-modules-of-the-framework-and-a-text-has-plural-and-select.md)). An application calls it from a scripts module of its own, and from its tests.

## The shape of every generator

Each generator takes a `Config`, built with `withXxx(…)` from the application's base folder, and answers a `GeneratedFiles`: the files it makes, with their content, and the folders it owns.

```kotlin
val files = GenerateDesignTokens.render(
    GenerateDesignTokens.Config(base)
        .withSource(Path.of("design/tokens.json"))          // paths relative to the base, as the notices name them
        .withPrefix("books")
        .withKotlin(Path.of("design/src/commonMain/kotlin/com/example/books/design"), "com.example.books.design")
        .withCss(Path.of("backend/src/main/resources/landing/tokens.css"))
        .withCommand("./gradlew :books-scripts:generateDesignTokens"),
)
files.write()          // writes the files that changed; under the folders it owns, deletes what nothing makes any more
files.assertFresh()    // in a test: fails naming each file missing, stale or left over, and the command that fixes it
```

`problems()` gives the same list as text. A generated file starts with a notice that names its source and its command.

## The generators

| Generator | From | Writes | The application gives |
|---|---|---|---|
| `GenerateViewContract` | the presentation's scopes, read by reflection, with the KDoc of their sources | for each React client, one file per source file of scopes: the state typed, a sender per event with its code, a writer per field of a form (`field`, `liveField`: text, number, boolean, enum, day, moment or time; it keeps the view's state of the field too, ADR 0153), a field's mark (`markOf`) documented as the mark of its field (ADR 0157), a day, a moment and a time as ISO text, typed `IsoDate`, `IsoDateTime`, `IsoTime` in TypeScript (branded strings of a generated `iso.ts`, with `of(text)`) and `LocalDate?`, `LocalDateTime?`, `LocalTime?` in Kotlin/JS ([ADR 0156](../../../docs/adr/0156-a-day-a-moment-and-a-time-travel-as-iso-text-typed-in-every-client.md)), the `CLASS_ID` (in TypeScript also alone, in a `CartScope.id.ts` beside the file, for views that come on demand, [ADR 0205](../../../docs/adr/0205-the-contract-gives-each-scopes-id-apart-from-its-emitter.md)), and the structures and enums the scopes carry (an enum: a `const` object and a type of one name in TypeScript, an enum class with `of(name)` in Kotlin/JS; a constant that is no identifier or a reserved word is refused, and so are two outputs on one path and two types of one name in one file or Kotlin package; [ADR 0149](../../../docs/adr/0149-a-scopes-enum-keeps-its-constants-in-the-view-contract.md)); a term of a list's order (`SortTerm`) over the enum of its fields, `{ field: E; descending: boolean }` in TypeScript and the framework's `SortTerm<E>` in Kotlin/JS, which an event sends as `NAME:desc,…` ([ADR 0151](../../../docs/adr/0151-a-lists-order-is-typed-terms-from-the-address-to-the-criteria.md)); for the Kotlin/JS client, a hook `useXScope(props)` too | the application's class (its package and below are read), the message type, the source folders, each client's folder and package |
| `GenerateMessages` | a catalog: one folder per language, with JSON files of keys and texts | the Kotlin runtime (`Messages.kt`), the languages (`Language`: `of(tag)` exact, `match(tag)` for any tag), the texts and one accessor per key (`<Prefix>Messages.kt`; each language's texts in blocks of 256 keys loaded on demand, at most 10000 keys a catalog), the presenters' factories (`<Prefix>MessageFactories.kt`), the TypeScript runtime, with the languages as a `const` object and a type (`Language.PT_BR`; [ADR 0150](../../../docs/adr/0150-a-catalogs-language-is-found-by-its-tag-or-matched.md)) and each language but the default in a file of its own, loaded by `loadLanguage`; a module's catalog (`withModuleOf`): its keys, its accessors and its `<Prefix>Catalog`, which the application adds at start (`Messages.add`), its texts carried in the TypeScript by `withModule` | the catalog, the default language, the prefix, each output, the modules |
| `GenerateDesignTokens` | `tokens.json`, and `tokens.<mode>.json` for each mode | a Kotlin object, a TypeScript module, CSS custom properties (each mode under its selector); a group inside a group adds its name to its tokens' (`color.brand.900`: `--x-color-brand-900`, `Color.Brand900`, `color.brand900`) | the prefix, the object's name, the title, each output, the modes |
| `GenerateOpenApi` | an `OpenApiWriter` (`framework-api-server`) | the OpenAPI document of the actions, as the server serves it | the writer, the target |
| `GenerateJooqSchema` | a database: H2 in memory unless a JDBC URL is given (`jdbc:h2:` or `jdbc:postgresql:`) | the jOOQ classes of the schema | the database, the schema, what to include and exclude, a preparation run on the connection first (the application's DDL), the target folder and package; every `DATE` and `TIMESTAMP` column (without time zone) is bound with `framework-jooq`'s `Zoneless` types, and every binary column (`VARBINARY`, `BINARY`, `BLOB`, `BYTEA`) with its `Binary.BytesBinding`, by `setBytes` |

`GenerateMessages.read` and `check` read a catalog and list what is wrong with it: a language that misses a key or has one too many, a key with other placeholders or types in another language, two keys that make the same Kotlin name, a language with no plural rules, a language without the `format.*` keys the formatting reads.

## The texts

A text fills placeholders: `{name}`, `{n,number}`, `{d,date}`, `{t,datetime}` and `{m,message}`. It may also hold a plural and a select, in the ICU form:

- `{n, plural, =0 {No books} one {# book} other {# books}}` shows the branch of the exact number (`=0`, `=1`, …), else the branch of the number's plural category in the language (`zero`, `one`, `two`, `few`, `many`), else `other`. `#` inside it is the number, formatted as `{n,number}`.
- `{g, select, female {She} male {He} other {They}}` shows the branch named by the value, else `other`.
- A branch holds text, placeholders, and plurals and selects of its own. `other` is required in both.

The TypeScript runtime asks `Intl.PluralRules` for the category. The Kotlin runtime has no CLDR of its own on every target: the generator writes the rules of the catalog's languages into the catalog file, from its table (`PluralRules`: English, German, Italian, Spanish, French, Portuguese and European Portuguese). A catalog in a language the table lacks is refused.

The accessor and the factory of a key take a `Number` for a plural and a `String` for a select.

## The checks

- `ScopeChecks.assertStructsEqualByValue(model)` fails for a structure a scope carries that is not equal by value: the scope would not see that it changed.
- `ScopeChecks.assertStructsWriteTheContract(model)` makes each structure by its constructor and fails for one that writes other than the contract says: a field missing or too many, a value of another kind, an empty list, a field written for a `null`. A structure that refuses made-up values, or an interface that a structure holds, needs a sample: `assertStructsWriteTheContract(model, Code("42"))`; what a sample writes for a `null` is not checked.
- `PlaceKeysCheck.assertSound(sources, places)` reads the keys classes of the places: their prefixes and names, the tables of parameters and attributes, the intent read only in a keys class, each `PLACE` once, the places the same as the application's, and the parent tree.

## Dependencies

`framework-cube`, `framework-cube-remote-backend` and `framework-api-server` (the scopes and the API document it reads), `jooq-codegen`, Gson and `kotlin-reflect`.
