package br.com.wdc.framework.codegen

import br.com.wdc.framework.codegen.sample.badfield.TagsApp
import br.com.wdc.framework.codegen.sample.badpresenter.TabsApp
import br.com.wdc.framework.codegen.sample.badstructure.CellsApp
import br.com.wdc.framework.codegen.sample.campaign.CampaignText
import br.com.wdc.framework.codegen.sample.form.AddressApp
import java.nio.file.Path
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A form's fields: each one a writer of the emitter, one kept for the next event, one live as a silent event. */
class ViewContractFieldTest {

    private fun config(app: KClass<*>) = GenerateViewContract.Config(Path.of(""))
        .withApplication(app)
        .withMessageType(CampaignText::class)
        .withSources(Path.of("src/test/kotlin/br/com/wdc/framework/codegen/sample"))
        .withTypeScript(Path.of("ts"))
        .withKotlin(Path.of("kt"), "form.contract")

    private val files = GenerateViewContract.render(config(AddressApp::class))

    private fun section(file: String, start: String, end: String): String {
        val content = files.content(file)
        val from = content.indexOf(start)
        assertTrue(from >= 0, "$file has no\n$start\nin\n$content")
        return content.substring(from, content.indexOf(end, from) + end.length)
    }

    @Test
    fun inTypeScript_aFieldIsReadInTheState_andWrittenByItsEmitter() {
        val file = "ts/AddressScope.ts"
        val content = files.content(file)
        assertTrue(content.contains("  street?: string\n") && content.contains("  number?: number\n"), content)
        val street = section(file, "  readonly street = ", "  }\n")
        assertTrue(street.contains("(street: string | null): void"), street)
        assertTrue(street.contains("bridge.setField(vsid, 'street', street)"), street)
        assertFalse(street.contains("submit"), "a field kept for the next event sends nothing of its own")
        val postalCode = section(file, "  readonly postalCode = ", "  }\n")
        assertTrue(postalCode.contains("bridge.setField(vsid, 'postalCode', postalCode)"), postalCode)
        assertTrue(postalCode.contains("bridge.submitSilent(vsid, 2)"), postalCode)
        assertTrue(section(file, "  readonly delivery = ", "  }\n").contains("(delivery: Delivery | null)"))
        assertTrue(
            content.indexOf("readonly onSave") < content.indexOf("readonly street") &&
                content.indexOf("readonly street") < content.indexOf("readonly postalCode"),
            "the events, then the fields in the order the scope declares them",
        )
    }

    @Test
    fun inKotlin_aFieldIsWrittenByItsEmitter_asTheStateCarriesIt() {
        val file = "kt/form/contract/AddressScope.kt"
        val street = section(file, "    fun street(", "    }\n")
        assertTrue(street.contains("bridge.setField(vsid, \"street\", street)"), street)
        assertFalse(street.contains("submit"), street)
        val postalCode = section(file, "    fun postalCode(", "    }\n")
        assertTrue(postalCode.contains("bridge.submitSilent(vsid, 2)"), postalCode)
        // a Kotlin/JS Long goes as a JS number, an enum as its constant's name
        assertTrue(section(file, "    fun number(", "    }\n").contains("(number: Long?)"))
        val number = section(file, "    fun number(", "    }\n")
        assertTrue(number.contains("bridge.setField(vsid, \"number\", number?.toDouble())"), number)
        val delivery = section(file, "    fun delivery(", "    }\n")
        assertTrue(delivery.contains("bridge.setField(vsid, \"delivery\", delivery?.name)"), delivery)
    }

    @Test
    fun aDayAMomentAndATime_areTheirIsoTypesInTypeScript() {
        val file = "ts/AddressScope.ts"
        val content = files.content(file)
        assertTrue(content.contains("import type { IsoDate } from './iso'\n"), content)
        assertTrue(content.contains("import type { IsoDateTime } from './iso'\n"), content)
        assertTrue(content.contains("  movesOn?: IsoDate\n"), content)
        assertTrue(content.contains("  madeAt?: IsoDateTime\n"), content)
        assertTrue(content.contains("  opensAt?: IsoTime\n"), content)
        assertTrue(section(file, "  readonly onMoveTo = ", "  }\n").contains("(day: IsoDate | null): void"))
        assertTrue(section(file, "  readonly movesOn = ", "  }\n").contains("(movesOn: IsoDate | null): void"))
        val iso = files.content("ts/iso.ts")
        assertTrue(iso.contains("export type IsoDate = string & { readonly __iso: 'date' }"), iso)
        assertTrue(iso.contains("export const IsoDate = {"), iso)
        assertTrue(iso.contains("""/^(\d{4})-(\d{2})-(\d{2})$/"""), "the patterns as the client reads them: $iso")
    }

    @Test
    fun aDayAMomentAndATime_areTheKotlinxTypesInKotlin_readByTheBridge_andSentAsIsoText() {
        val file = "kt/form/contract/AddressScope.kt"
        val content = files.content(file)
        assertTrue(content.contains("import kotlinx.datetime.LocalDate\n"), content)
        assertTrue(content.contains("val madeAt: LocalDateTime? get() = scope.dateTime(\"madeAt\")"), content)
        assertTrue(content.contains("val opensAt: LocalTime? get() = scope.time(\"opensAt\")"), content)
        val moveTo = section(file, "    fun onMoveTo(", "    }\n")
        assertTrue(moveTo.contains("(day: LocalDate?)"), moveTo)
        assertTrue(moveTo.contains("bridge.setFormField(vsid, \"p.day\", IsoText.of(day))"), moveTo)
        val movesOn = section(file, "    fun movesOn(", "    }\n")
        assertTrue(movesOn.contains("bridge.setField(vsid, \"movesOn\", IsoText.of(movesOn))"), movesOn)
    }

    @Test
    fun aFormFieldHoldsAScalarOrAnEnum_sinceItsWriterKeepsTheStateWithTheValueItSends() {
        val failure = assertFailsWith<IllegalStateException> { GenerateViewContract.render(config(TagsApp::class)) }
        assertTrue(failure.message!!.contains("TagsScope.tags: a form field holds"), failure.message)
    }

    @Test
    fun aPropThatHoldsPresenters_isRefused_atAnyDepth() {
        val failure = assertFailsWith<IllegalStateException> { GenerateViewContract.render(config(TabsApp::class)) }
        assertTrue(
            failure.message!!.contains("TabsScope.tabs would send a Tab to the client, which is no data"),
            failure.message,
        )

        val inside = assertFailsWith<IllegalStateException> { GenerateViewContract.render(config(CellsApp::class)) }
        assertTrue(
            inside.message!!.contains("Cell.tab would send a Tab to the client, which is no data"),
            inside.message,
        )
    }

    @Test
    fun aMark_isAPropOfTheState_documentedAsTheMarkOfItsField() {
        val ts = files.content("ts/AddressScope.ts")
        val tsMark = "  /** The mark of `postalCode`: what is wrong with its value, none when nothing is. " +
            "Shown under the field. */\n  postalCodeError?: string\n"
        assertTrue(ts.contains(tsMark), ts)
        assertFalse(ts.contains("readonly postalCodeError"), "a mark has no writer: the presenter sets it")

        val kt = files.content("kt/form/contract/AddressScope.kt")
        assertTrue(kt.contains("The mark of `postalCode`: what is wrong with its value, none when nothing is."), kt)
        assertTrue(kt.contains("val postalCodeError: String? get() = scope.string(\"postalCodeError\")"), kt)
    }
}
