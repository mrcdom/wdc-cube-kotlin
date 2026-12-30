# 0175. The structures of the actions get their codecs generated

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0098](0098-what-the-platform-shapes-and-what-is-kept-on-purpose.md) (codecs are no longer listed as forced by the platform); the lists are now [0176](0176-what-the-platform-shapes-after-the-review-of-the-deviations.md).

## Context

Every structure of an action (a query's answer, a write's body, the session's tokens) carried a codec written by hand in its companion object. The codec repeated each field's name, its kind, and whether it may be missing or `null`, all of which the class's primary constructor already says. A field added to the class and forgotten in the codec compiled and went missing on the wire.

[0098](0098-what-the-platform-shapes-and-what-is-kept-on-purpose.md) recorded the hand-written codecs as forced, because common code has no reflection outside the JVM. That holds for reading a class at run time, but not at compile time: KSP runs on the common code of a Kotlin Multiplatform module and generates plain Kotlin that every target compiles.

## Decision

- **`@JsonRecord` marks a structure whose codec is generated** from its primary constructor by `framework-api-processor`, a KSP processor published with the framework. The codec is an internal object named by the class's enclosing types and its name followed by `Codec`, and the companion hands it out: `companion object Codec : JsonCodec<ProductItem> by ProductStructsProductItemCodec`. A caller still writes only the class's name ([0085](0085-one-name-for-each-public-concept.md)), and a companion keeps its other members (`Checkout.ID`).
- **The rules come from the types**:
  - each `val` goes under its name, in order, unless `@JsonField(name)` gives another;
  - a type that is not nullable must be there; a missing value is refused with `api.INVALID_INPUT`, with the same texts as before;
  - a nullable type reads as `null` when it is missing, and writes `null` unless `@JsonField(omitNull = true)` leaves it out;
  - a list missing or `null` reads as an empty list, unless it is nullable or `@JsonField(required = true)`. A list never holds `null`;
  - `required` applies to a `String` (blank text refused on write and read) and to a `List`;
  - `@JsonRecord(what)` names the structure in the refusals; by default it is the class's name in words.
- **A structure the rules cannot express keeps a codec written by hand.** These are a type outside the supported ones and a map, such as `ApiErrorBody.params`, left out when empty. Each mistake is a compile error on the declaration that causes it: a class that is generic or private, a missing companion, a parameter that is not a `val`, `List<T?>`, `required` or `omitNull` where they do not apply, or two parameters with the same JSON name.
- **A module turns it on** with the KSP plugin and `kspCommonMainMetadata(project(":framework-api-processor"))`; the root build adds the generated folder to `commonMain` and orders the tasks after the processor.
- **The sample contract of the framework's tests** lives in an unpublished module, `framework-api-sample`, compiled as common code. KSP has no run for a module's common tests, and the sample is what a reader copies, so it shows the generated form.
- **The mark of a write that opens its own transactions stays on the registry** (`register(…, ownTransactions = true)`, [0163](0163-every-implementation-is-an-object-made-for-each-call.md)). It is a fact of the action, known without making an object for a call.

## Consequences

- The codecs of `framework-api` (the session's structures) and of `store-api` are generated; the hand-written ones are gone. The wire is the same: the round-trip, wire and required-field tests pass as they were, and `docs/openapi.json` is unchanged.
- Three refusals change. A list missing or `null` reads as empty, where it was refused; an empty checkout is still refused by its action as `purchase.INVALID_ITEM`. A missing nested object says "is required". A `null` item in a list is refused as the field missing.
- `framework-api`'s API grows by the two annotations, the readers of `CodecFields` the generated code uses (`boolean`, `longOrNull`, `intOrNull`, `doubleOrNull`, `booleanOrNull`, `bytesOrNull`, `nestedOrNull`, `list`) and `Codecs.listOf`. `OpenApiSchemas` names a property by `@JsonField(name)`.
- Dates and sort terms are not supported, because no contract carries them; a structure with one keeps a codec written by hand until one does.

## Alternatives not chosen

- **Keep the codecs written by hand:** the class and its codec say the same thing twice, and a field can go missing on the wire without a compile error.
- **kotlinx.serialization:** it brings its own model of names, defaults and errors, and a second JSON library beside the framework's reader and writer. The refusals would no longer be the API's `api.INVALID_INPUT` texts.
- **Generate from the JVM test run into the common tests:** it ties every target to the JVM's compilation, and the common tests cannot see code generated for the JVM.
