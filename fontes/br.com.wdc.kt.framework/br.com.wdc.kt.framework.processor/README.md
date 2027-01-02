# framework-processor

The symbol processors (KSP) of the framework: one writes the codecs of the actions' structures, the other the JSON of [the scopes' structures](#the-structures-of-the-scopes).

The first writes the `JsonCodec` of each structure marked `@JsonRecord` ([framework-api](../br.com.wdc.kt.framework.api/README.md)) while the structure's module compiles. The codec is an `internal object` of the structure's package, named after its enclosing types and its own name followed by `Codec` (`ProductStructs.ProductItem` → `ProductStructsProductItemCodec`), and the structure's companion hands it out:

```kotlin
@JsonRecord(what = "a product")
data class ProductItem(
    val id: Long,
    val name: String,
    @JsonField(omitNull = true) val description: String? = null,
) {
    companion object Codec : JsonCodec<ProductItem> by ProductStructsProductItemCodec
}
```

The code is plain Kotlin, with no reflection: one `out.name(…)` per parameter of the primary constructor, in their order, and a `read` that takes them back through `CodecFields`, by name, with the refusals of `framework-api`. It compiles for every target, and it is generated, not committed.

**Platforms:** JVM (it runs in the build). Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-processor` (from 0.6.0). It depends on the KSP API only: it writes the names of the types of `framework-api` and `framework-cube`, not the types.

## The rules

| Parameter | Written | Read |
|---|---|---|
| `String`, `Long`, `Int`, `Double`, `Boolean` | its value | missing or `null`: "The field 'x' of … is required" (a text: "… must be a text"); of another kind: "… must be a whole number", "… must be a text", … |
| `ByteArray` | Base64 text | Base64 text, or "… must be Base64" |
| an enum | its companion, when that is its `JsonCodec`, or else its name | the same; a name it does not know fails |
| a class whose companion is its `JsonCodec` | through that codec (another structure, generated or written by hand) | the same; missing or `null`: required |
| `List<T>` of any of the above | a JSON array | missing or `null`: an empty list; a `null` item: the field is required |
| a nullable type (`String?`, `List<T>?`, …) | `null` as `null`, or left out with `@JsonField(omitNull = true)` | missing or `null`: `null` |

`@JsonField(name = "…")` puts a parameter under another name, and the OpenAPI document of `framework-api-server` names its property so. `@JsonField(required = true)` on a `String` refuses a text missing, `null` or blank, when the codec writes and when it reads (`Codecs.required`); on a `List`, a list missing or `null` is refused rather than read as an empty one; on a number, a boolean or bytes, which are refused when missing anyway, it changes nothing in the codec. The OpenAPI document lists every field marked so in its schema's `required`. A name the structure has no parameter for is skipped. `@JsonRecord(what = "…")` names the structure in the refusals; by default it is its name in words (`PurchaseLine` → "the purchase line").

It refuses, with a compile error on the declaration that causes it: a `@JsonRecord` that is not a class, or is private, protected or generic, or sits inside a private or protected type; one without a primary constructor, or without its codec companion (the message says what to declare); a constructor parameter that is not a `val` (a `var` included); a parameter whose type does not resolve; a parameter of a type it has no codec for (a `Map`, a date…), whose structure then keeps a codec written by hand; a list of a nullable type; `required` on a nullable type or on a structure; `omitNull` on a type that is not nullable; and two parameters under one JSON name.

## The structures of the scopes

A structure a scope carries, marked `@ScopeStruct` ([framework-cube](../br.com.wdc.kt.framework.cube/README.md)), has its JSON written from its primary constructor too. The generated `internal object` is named after the enclosing types and the class's own name followed by `Json`, and the class calls it:

```kotlin
@ScopeStruct
data class PetCard(val id: Long, val name: String, val picture: Download? = null) : ScopeValue {
    override fun writeJson(json: ExtensibleObjectOutput) = PetCardJson.write(json, this)
}
```

Each parameter goes under its name, in their order, written as a scope's field writes it (`ScopeValue.write`), and a `null` is left out. There is nothing to read: a structure of a scope only goes to the client. A property of the body does not go.

It refuses, with a compile error: what is not a `data class`, or is private, protected or generic; a class that is no `ScopeValue` or has no `writeJson` of its own (the message says what to declare); a parameter that is a `var`, or private; and one of a type that does not go to a remote view: a text, a number, a `Boolean`, an enum, a day, a moment, a time, a `SortTerm`, a `Download`, a `ScopeValue`, or a list or a map of them does. A list says what it holds (`List<*>` is refused). What a map holds is not looked into. Two structures whose generated objects would have one name in one package are refused, here and for `@JsonRecord`.

## Wiring

A multiplatform module runs it once on its common code, into the common source set, as shown in the [framework-api README](../br.com.wdc.kt.framework.api/README.md#example). In this repository the root `build.gradle.kts` does that wiring for every multiplatform module that applies the KSP plugin, and a module only adds the processor:

```kotlin
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.ksp)
}

dependencies {
    add("kspCommonMainMetadata", project(":framework-processor"))
}
```

A JVM module takes it as `ksp(project(":framework-processor"))`, or `kspTest(…)` for its tests' structures (`kspTestFixtures(…)` for those of its test fixtures, as in `framework-api-server`). KSP has no run for `commonTest`: a structure declared in the common tests keeps a codec written by hand.

## Tests

`JsonRecordProcessorTest` compiles structures with the processor in the test ([kotlin-compile-testing](https://github.com/ZacSweers/kotlin-compile-testing), KSP2), then writes and reads them through the generated codec, and checks each refusal. The structures of `framework-api` and of the WDC Store are generated by it too, and their round-trip and wire tests check the result.

`ScopeStructProcessorTest` does the same for the scopes' structures: what the generated object writes, and each refusal.

## Files

```
src/main/kotlin/br/com/wdc/framework/processor/
├── JsonRecordProcessor.kt    # JsonRecordProcessorProvider, JsonRecordProcessor
├── ScopeStructProcessor.kt   # ScopeStructProcessorProvider, ScopeStructProcessor
└── Symbols.kt                # What both read of the symbols, and how they write a name
src/main/resources/META-INF/services/
└── com.google.devtools.ksp.processing.SymbolProcessorProvider
src/test/kotlin/br/com/wdc/framework/processor/
├── JsonRecordProcessorTest.kt
└── ScopeStructProcessorTest.kt
```
