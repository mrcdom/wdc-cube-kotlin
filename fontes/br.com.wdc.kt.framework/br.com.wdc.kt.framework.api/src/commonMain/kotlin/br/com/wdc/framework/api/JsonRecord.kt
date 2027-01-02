package br.com.wdc.framework.api

/**
 * A structure of an action whose [JsonCodec] is generated from its primary constructor, at compile time, by the
 * framework's symbol processor (`framework-api-processor`, run by KSP): plain Kotlin with no reflection, the same on
 * every platform. The codec is an object of the class's package, named by the class's enclosing types and its own name
 * followed by `Codec` (`ProductStructs.ProductItem` → `ProductStructsProductItemCodec`), and the class's companion
 * hands it out, so the class is still its own codec:
 *
 * ```kotlin
 * @JsonRecord
 * data class ProductItem(val id: Long, val name: String) {
 *     companion object Codec : JsonCodec<ProductItem> by ProductStructsProductItemCodec
 * }
 * ```
 *
 * Each parameter of the primary constructor, each a `val`, goes under its name, in their order, unless
 * [JsonField.name] gives another; a name the class has no parameter for is skipped when read. A parameter of a type
 * that is not nullable must be there: a missing or `null` number, flag or object is refused with
 * [Api.Error.INVALID_INPUT] ("The field 'id' of a product is required"), and a text that is not one, or a value of
 * another kind, says what it must be ("… must be a whole number"). A nullable one reads as `null` when it is missing,
 * and writes `null`, unless [JsonField.omitNull] leaves it out. A list missing or `null` reads as an empty list, unless
 * it is nullable (then `null`) or [JsonField.required]; a list never holds `null`: a `null` item is the field
 * missing.
 *
 * A parameter is a `String`, a `Long`, an `Int`, a `Double`, a `Boolean`, a `ByteArray` (Base64 text), an enum (its
 * companion when that is its codec, or else by name), a class whose companion is its `JsonCodec` (another structure,
 * generated or written by hand), or a `List` of any of them; anything else is a compile error on the parameter, and
 * its class keeps a codec written by hand.
 *
 * @param what what the structure is, for the refusals: `"the credentials"` in "The field 'proof' of the credentials is
 *   required". By default the class's name in words: `PurchaseLine` → `"the purchase line"`.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
@MustBeDocumented
annotation class JsonRecord(val what: String = "")

/**
 * A parameter of a [JsonRecord] that does not follow the defaults: another name in the JSON, a value required, or a
 * `null` left out. The OpenAPI document reads [name] too, so it names the property as the codec does.
 *
 * On a constructor's `val`, the annotation without an explicit target lands on the field, as `@ApiDoc` does.
 *
 * @param name the name in the JSON; the parameter's name when blank
 * @param required on a `String`, a text missing, `null` or blank is refused with [Api.Error.INVALID_INPUT] both when
 *   the codec writes and when it reads ([Codecs.required]); on a `List`, a list missing or `null` is refused when read,
 *   rather than read as an empty one; on a number, a boolean or bytes, which the codec refuses when missing anyway, it
 *   changes nothing in the codec. Every field marked so is listed in its schema's `required` in the OpenAPI document.
 *   Not on a structure, nor on a nullable type
 * @param nullable `null` is a value of its own, told from an empty list: a change whose list may be left out ("`null`:
 *   the items stay as they are"). The type says it already to the codec; the mark says it in the OpenAPI document,
 *   whose property is `nullable`. Only on a `List<…>?`
 * @param omitNull a `null` is left out when written, rather than written as `null`. Only on a nullable type
 */
@Target(AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class JsonField(
    val name: String = "",
    val required: Boolean = false,
    val omitNull: Boolean = false,
    val nullable: Boolean = false,
)
