package br.com.wdc.framework.codegen

import br.com.wdc.framework.codegen.sample.campaign.CampaignApp
import br.com.wdc.framework.codegen.sample.campaign.CampaignText
import br.com.wdc.framework.codegen.sample.orders.Circle
import br.com.wdc.framework.codegen.sample.orders.Code
import br.com.wdc.framework.codegen.sample.orders.OrdersApp
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.cube.Download
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeError
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.file.Path
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** What the structures of the sample applications write, against their contract. */
class ScopeChecksTest {

    private fun model(application: KClass<*>, message: KClass<*> = CampaignText::class) = GenerateViewContract.model(
        GenerateViewContract.Config(Path.of(""))
            .withApplication(application)
            .withMessageType(message)
            .withSources(Path.of("src/test/kotlin/br/com/wdc/framework/codegen/sample"))
            .withTypeScript(Path.of("ts")),
    )

    @Test
    fun structuresThatWriteTheContract_pass() {
        val model = model(CampaignApp::class)
        ScopeChecks.assertStructsEqualByValue(model)
        ScopeChecks.assertStructsWriteTheContract(model)
    }

    @Test
    fun aMessageThatIsAPlainText_isNoStructure() {
        val model = model(OrdersApp::class, String::class)
        assertTrue(String::class !in model.structs)
        val error = model.structs.getValue(ScopeError::class)
        assertEquals(GenerateViewContract.Scalar(GenerateViewContract.Scalar.Kind.STRING), error.fields.single { it.name == "message" }.type)
        assertTrue(ScopeChecks.structsThatWriteOtherwise(model, Code("42"), Circle(1)).none { "ScopeError" in it })
    }

    @Test
    fun eachOneThatWritesOtherwise_isNamed_withWhatItDoes() {
        val model = model(OrdersApp::class)
        assertEquals(
            listOf(
                "Careless writes name when it is null",
                "Careless.id is no number: \"7\"",
                "Forgetful writes [id], and the contract says [id, name]",
                "Hollow writes note when it is null",
                "Hollow.items is no list of what it holds: []",
            ),
            ScopeChecks.structsThatWriteOtherwise(model, Code("42"), Circle(1)).sorted(),
        )
        assertFailsWith<AssertionError> { ScopeChecks.assertStructsWriteTheContract(model, Code("42"), Circle(1)) }
    }

    @Test
    fun aStructureThatCannotBeMade_isAProblem_untilAValueOfItIsGiven() {
        val problem = ScopeChecks.structsThatWriteOtherwise(model(OrdersApp::class)).single { "Code" in it }
        assertEquals(
            "${Code::class.qualifiedName} cannot be made to be checked, give a value of it: " +
                "java.lang.IllegalArgumentException: digits only",
            problem,
        )
        assertTrue(ScopeChecks.structsThatWriteOtherwise(model(OrdersApp::class)).any { "Drawing" in it }, "it holds an interface")
    }

    @Test
    fun aDownload_writesTheFieldsOfTheContract_andLeavesOutWhatIsFalseOrAbsent() {
        val download = model(OrdersApp::class).structs.getValue(Download::class)
        val scope = object : Scope() {
            var file by downloadProp()
        }
        fun written(urlOf: (Download) -> String?): JsonObject {
            val json = JsonStreamWriter()
            Scope.writingDownloads(urlOf) { scope.write("1:1", json) }
            return JsonParser.parseString(json.result()).asJsonObject.getAsJsonObject("file")
        }

        scope.file = Download.of("receipt.txt", "text/plain", "hello".encodeToByteArray()).inline()
        val full = written { "download/1?exp=1&sig=s" }
        assertEquals(download.fields.map { it.name }.toSet(), full.keySet())
        assertTrue(full.get("inline").asBoolean)

        scope.file = Download.of("receipt.txt", "text/plain", "hello".encodeToByteArray())
        assertEquals(setOf("name", "type"), written { null }.keySet(), "without an address nor inline")
    }
}
