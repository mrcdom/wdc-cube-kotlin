# 0150. A catalog's language is found by its tag, or matched to one

- **Date:** 2026-12-30
- **Status:** Accepted

## Context

`GenerateMessages` writes the catalog's languages for each technology. In Kotlin they were already an enum, `Language(val tag: String)`, the default first, with `Default` and `of(tag)`. But `of` never failed: it matched any tag to the catalog's language (`pt` and `pt_BR` find `PtBr`, an unknown tag the default). Code that held a tag of the catalog itself (a stored preference, a column per language) could not ask whether the catalog has it; `Language.of("fr-FR")` answered `EnUs`.

In TypeScript the languages were a tuple of tags, `LANGUAGES`, and a union `Language` over it, with `DEFAULT_LANGUAGE` the tag of the default. A language had no name to point at there: code that would decide by one could only write its tag as a text (`language === 'pt-BR'`), where Kotlin code names `Language.PtBr`, as the WDC Store's tests do. And the Kotlin constants were the tag's parts in PascalCase (`EnUs`), where the view contract writes an enum's constants as Kotlin declares them, in upper snake case (`AlertSeverity.ERROR`). No Store view decides by language yet; each picks its texts by matching the platform's tag.

## Decision

- **Kotlin:** `Language.of(tag)` is the language whose tag is `tag`, as the catalog writes it, or `null`; `Language.match(tag)` is the catalog's language for any tag, as `of` chose it before: the same tag, ignoring case and reading `_` as `-`, else the same base language, else `Default`. `Messages.of(tag)` matches, as it did.
- **The constants are the tag in upper snake case**, in Kotlin and in TypeScript: `en-US` is `EN_US`, `pt-BR` is `PT_BR`, `pt` is `PT`. The generator refuses a catalog whose tag would make no constant (a tag is letters and digits, the first a letter, in parts joined by `-` or `_`), or two tags that would make the same one (`pt-BR` and `pt_BR`). The Kotlin enum keeps its `tag`.
- **TypeScript:** the languages are written as the view contract writes an enum ([ADR 0149](0149-a-scopes-enum-keeps-its-constants-in-the-view-contract.md)): a `const` object and a type of one name, whose constants are the Kotlin ones and whose values are the tags.

  ```ts
  export const Language = {
    EN_US: 'en-US',
    PT_BR: 'pt-BR',
  } as const
  export type Language = (typeof Language)[keyof typeof Language]

  export const LANGUAGES: readonly Language[] = Object.values(Language)
  export const DEFAULT_LANGUAGE: Language = Language.EN_US
  ```

  `languageOf(tag)` still matches a browser's tag to one of them, and now reads every `_` as `-`, as the Kotlin does (it read only the first).
- **The tag stays what travels.** A text is found and formatted by its language; a `ClientLocale`, `Accept-Language` and `ApiLocales` keep tags.

## Consequences

- Kotlin code that called `Language.of` to match a platform's tag calls `Language.match`; one that asked for the catalog's own tag gets `null` for another. The compiler flags a call whose result is used where a `Language` is required (`Messages(Language.of(tag))`, a member read without `?.`), but not one compared with `==`, put in a string template or passed as `Any?`: those compile and see `null` at run time, so each call needs a look. In the WDC Store only tests called it; the views go through `Messages.of`.
- Kotlin code that names a language (`Language.PtBr`) names it in upper snake case (`Language.PT_BR`).
- The TypeScript type `Language` is the same union of tags as before, and `LANGUAGES`, `DEFAULT_LANGUAGE` and `languageOf` keep their names and values, so a view that used them does not change. `LANGUAGES` is no longer a tuple type: it is a `readonly Language[]`.

## Alternatives considered

- **Keep `of` as the match and add an exact lookup under another name.** It keeps the calls, but the name that reads as "the language of this tag" would still answer one for any tag.
- **Keep the PascalCase constants (`PtBr`) in both.** They match nothing else the generators write: an enum of the view contract keeps the constants Kotlin declares, in upper snake case, and so do Kotlin enums by convention.
- **Upper snake case in TypeScript only.** The constants would differ from the Kotlin ones, which name the same languages in the same repository.
