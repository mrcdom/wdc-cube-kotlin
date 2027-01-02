# 0134. The generators and the migrations are modules of the framework, and a text has plural and select

- **Date:** 2026-12-26
- **Status:** Accepted; amended by [0174](0174-the-framework-serves-the-actions-and-no-rest-toolkit.md): the API document is given to `GenerateOpenApi` as an `OpenApiWriter` (`withDocument`), and `RestApi` is gone

## Context

The WDC Store's `:store-scripts` held the generators of the remote views' contract, the UI texts, the design tokens and the jOOQ schema, and the runner of the schema migrations. The guard tests that keep each output fresh lived in `:store-scripts` and `:store-tests`. An application built on the framework had to copy them, and each copy would drift from the others. Each generator also found its files from paths of the Store's own.

A text could only fill placeholders ([ADR 0076](0076-ui-texts-are-grouped-by-screen-and-their-arguments-are-typed.md)). A count ("1 item", "3 items") or a choice by a value ("he", "she", "they") needed a key per form, and a choice in the presenter. Each language counts in its own way: Brazilian Portuguese and French take 0 as singular, Italian and Spanish do not, and many have a form for millions.

## Decision

- **Two modules of the framework, both JVM only,** published with the others. An application uses them from a scripts module of its own and from its tests.
  - `framework-codegen` holds `GenerateViewContract`, `GenerateMessages`, `GenerateDesignTokens`, `GenerateOpenApi` and `GenerateJooqSchema`. Each takes a `Config`, built with `withXxx(…)` from the application's base folder, and answers a `GeneratedFiles`: the files it makes and the folders it owns. `write()` writes the files whose content changed, and deletes, under those folders, what nothing makes any more. `problems()` and `assertFresh()` are what a guard test calls; each problem names the file and the command that fixes it. `ScopeChecks` and `PlaceKeysCheck` hold the checks of the structures a scope carries and of the places' keys classes.
  - `framework-migration` holds `Migration` (a name and its steps), `MigrationRunner`, which runs each step its log does not hold and records it in the same transaction, and `MigrationLog`, the table that records them: `EN_MIGRATION_LOG` with `SQ_MIGRATION_LOG`, unless the application names its own. On PostgreSQL the runner locks the log table until the step's transaction ends, so two instances starting together run each step once.
- **What an application decides goes in the configuration, not in the generator:**
  - for the contract: the application's class (whose package and below hold the scopes), the message type, the source folders for the KDoc, and each client's output;
  - for the texts: the catalog, its default language, the prefix of the names, and each output;
  - for the tokens: the prefix, the object's name, the title, each output and the modes;
  - for the API document: the `RestApi` and the target;
  - for jOOQ: the database (H2 in memory unless a `jdbc:h2:` or `jdbc:postgresql:` URL is given), the schema, what to include and exclude, a preparation run on the connection first, and the target.
- **A design token may change by mode.** Beside `tokens.json`, `tokens.<mode>.json` holds only the tokens that change in that mode. The CSS output writes the base under `:root` and each mode under the selector its configuration gives (`[data-theme="dark"]`). A mode file that is missing, names a token the base lacks or gives one another type is refused, whichever outputs are configured. The Kotlin and TypeScript outputs keep the base.
- **A text may hold a plural and a select,** in the ICU form:
  - `{n, plural, =0 {No items} one {# item} other {# items}}` shows the branch of the exact number, else the branch of the number's plural category in the language (`zero`, `one`, `two`, `few`, `many`), else `other`. `#` inside it is the number, formatted as `{n,number}`.
  - `{g, select, female {She} male {He} other {They}}` shows the branch named by the value, else `other`.
  - A branch holds text, placeholders, and plurals and selects of its own. `other` is required in both.
  - When the catalog is checked (by every render, and by the application's guard test), the generator refuses, naming the language and the key, among others: a selector twice, a category it does not know, a brace left open, or a type outside `number`, `date`, `datetime`, `message`, `plural` and `select`. Every language gives the same placeholders with the same types, inside the branches too.
- **The plural categories come from CLDR,** each runtime in its own way. The TypeScript runtime asks `Intl.PluralRules`. The Kotlin runtime runs on targets with no CLDR of their own, so the generator writes the rules of the catalog's languages into the catalog file (`pluralCategoryOf`), from a table it holds (`PluralRules`: English, German, Italian, Spanish, French, Portuguese and European Portuguese). A catalog in a language the table lacks is refused, naming it.
- **The accessors and the factories take the argument's type:** a `Number` for a plural, a `String` for a select.
- **The texts' Kotlin runtime is generated too.** `Messages.kt`, which formats a text, was hand-written beside the generated catalog. It is now written by `GenerateMessages` from a template of the module, into the application's package, like the TypeScript runtime.

## Consequences

- `:store-scripts` keeps only what is the WDC Store's: its migrations, `DBCreate`, `DBReset`, and `StoreCodegen`, which configures each generator (`./gradlew :store-scripts:generateViewContract`, `generateMessages`, `generateDesignTokens`, `generateJooqSchema`). The Store's tests call `assertFresh()`, `ScopeChecks` and `PlaceKeysCheck`. The contract and the jOOQ classes the generators write are the same as before; the texts' runtimes now read a text with a parser of braces, for plurals and selects, where they matched each placeholder alone.
- The API document is written by `OpenApiSpecTest`, with `-PacceptOpenApi`, because the routes need the Store's services, which the test environment provides.
- The framework's generators no longer find their files from the working directory: an application gives its base folder. The Store's `StoreCodegen` finds `fontes/` from the working directory when it is given none, as its Gradle tasks and tests run there.
- [ADR 0076](0076-ui-texts-are-grouped-by-screen-and-their-arguments-are-typed.md) still holds for the placeholders and each language's formats; this record adds plural and select to it.
- Tests: plural and select in en-US, pt-BR and it-IT, in both runtimes, TypeScript where Node is installed, as in the CI (`=0`, `=1`, `one`, `many`, `other`, nesting, `#` formatted in the language); a catalog without `other`, or with branches whose placeholders differ between languages, is refused; the token modes; the files written, kept and deleted; the migrations on H2.

## Alternatives considered

- **A CLDR library in the Kotlin runtime.** None runs on every Kotlin target the views use (JVM, Android, JS, Wasm, iOS). The table holds the languages listed above, and a new one is a few lines in `PluralRules`.
- **Keep the generators in the Store.** Every application would copy them, and the copies would drift.
