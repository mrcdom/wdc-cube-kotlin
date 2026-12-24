# 0107. A repeated name is read by its first value

- **Date:** 2026-12-24
- **Status:** Accepted

## Context

A query that repeats a name (`place?id=7&id=9`) keeps every value: the parser holds them in a list, and `CubeIntent.getParameterValue` returns that list. The typed getters (`getParameterAsString`, `getParameterAsLong` and the others, `getParameterAsBigDecimal` and `getParameterAsBigInteger` included) read the value through its text, so a repeated name gave `"[7, 9]"` as a string and the default, with a warning in the log, as a number. A page cannot rely on an address that a person or another page wrote by hand having each name once.

The bridge's `Base64.encode` turned bytes into text one character at a time, and `decode` let the platform's `InvalidCharacterError` through, whose text depends on the browser.

## Decision

- Every typed getter of `CubeIntent` (the members and the `BigDecimal`/`BigInteger` extensions) reads the first value of a repeated name. `getParameterValue` still returns what is kept, the list included, for a page that wants every value.
- `Base64.encode` of the TypeScript bridge turns bytes into text in blocks of 32 KiB (one `String.fromCharCode` call each; a whole large array as arguments would overflow the call stack). `decode` refuses text that is not Base64 with an `Error("Not Base64")`, the platform's error as its cause.

## Consequences

- An address with a repeated name reads as if it carried only the first value, instead of a text that no page expects. `CubeIntentAddressTest.aRepeatedName_keepsEveryValue_andTheGettersReadTheFirst` covers it.
- The bridge's error for a garbled ciphered value or peer public key says the same on every browser. `base64.test.ts` covers the refusal and a value of 300,000 bytes.
- The public API does not change.
