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

    @Test
    fun theBridge_isImportedFromWhereTheClientSays() {
        fun unit(config: GenerateViewContract.Config) = GenerateViewContract.render(
            config.withApplication(IdsApp::class).withMessageType(String::class).withTypeScript(Path.of("ts")),
        ).content("ts/archive/CampaignScope.ts")
        val byDefault = unit(GenerateViewContract.Config(Path.of("")))
        assertTrue(byDefault.contains("import bridge from 'wdc-cube-kotlin-remote-bridge-react'\n"), byDefault)
        val own = unit(GenerateViewContract.Config(Path.of("")).withBridgeImport("@root/bridge"))
        assertTrue(own.contains("import bridge from '@root/bridge'\n"), own)
        assertFalse(own.contains("remote-bridge-react"), own)
    }
}
