package consumer

import br.com.wdc.framework.codegen.GenerateViewContract
import br.com.wdc.framework.codegen.ScopeChecks
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The published modules at work in an application of someone else's: they load, and their generators run. */
class PublishedFrameworkTest {

    @Test
    fun aGeneratedCodec_readsWhatItWrote() {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
        val pet = NewPet("Mel", null)
        val json = JsonOutputFactory.createStringOutput()
        NewPet.write(json.output, pet)
        assertEquals(pet, NewPet.read(JsonInputFactory.createStringInput(json.resultString()).input))
    }

    @Test
    fun theViewContract_isGeneratedFromAScopeOfTheApplication() {
        val config = GenerateViewContract.Config(Path.of(""))
            .withApplication(PetScope::class)
            .withMessageType(String::class)
            .withTypeScript(Path.of("ts"))
        ScopeChecks.assertStructsWriteTheContract(GenerateViewContract.model(config))
        val files = GenerateViewContract.render(config)
        assertTrue(files.content("ts/PetScope.ts").contains("static readonly CLASS_ID = '5e1f0a7c93b2'"))
    }
}
