package br.com.wdc.framework.codegen

import br.com.wdc.framework.codegen.sample.ids.IdsApp
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The TypeScript emitter holds its view only when it has an event to send for it. */
class ViewContractEmitterTest {

    private val files = GenerateViewContract.render(
        GenerateViewContract.Config(Path.of(""))
            .withApplication(IdsApp::class)
            .withMessageType(String::class)
            .withSources(Path.of("src/test/kotlin/br/com/wdc/framework/codegen/sample/ids"))
            .withTypeScript(Path.of("ts")),
    )

    @Test
    fun anEmitterWithAnEvent_keepsItsView() {
        val emitter = files.content("ts/archive/CampaignScope.ts").substringAfter("class CampaignEmitter").substringBefore("class EntryRowEmitter")
        assertTrue(emitter.contains("  constructor(private readonly view: { readonly vsid: string }) {}\n"), emitter)
    }

    @Test
    fun anEmitterWithNoEvent_takesTheView_andKeepsNoUnusedField() {
        val emitter = files.content("ts/archive/CampaignScope.ts").substringAfter("class EntryRowEmitter")
        assertTrue(emitter.contains("  constructor(_view: { readonly vsid: string }) {}\n"), emitter)
        assertFalse(emitter.contains("private"), emitter)
    }
}
