package br.com.wdc.framework.codegen

import br.com.wdc.framework.codegen.sample.campaign.CampaignText
import br.com.wdc.framework.codegen.sample.ordering.MailingApp
import br.com.wdc.framework.codegen.sample.ordering.MailingSort
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A list's order a scope carries: its terms over the enum of its fields, in both clients' contract. */
class ViewContractSortTest {

    private val config = GenerateViewContract.Config(Path.of(""))
        .withApplication(MailingApp::class)
        .withMessageType(CampaignText::class)
        .withSources(Path.of("src/test/kotlin/br/com/wdc/framework/codegen/sample"))
        .withTypeScript(Path.of("ts"))
        .withKotlin(Path.of("kt"), "mailing.contract")

    private val files = GenerateViewContract.render(config)

    private fun assertHas(file: String, vararg lines: String) {
        val content = files.content(file)
        for (line in lines) assertTrue(content.contains(line), "$file has no\n$line\nin\n$content")
    }

    @Test
    fun theFieldsEnum_isATypeOfTheContract() {
        val enum = GenerateViewContract.model(config).enums.getValue(MailingSort::class)
        assertEquals(listOf("NAME", "SENT_AT"), enum.constants)
        assertHas("ts/MailingSort.ts", "export const MailingSort = {\n", "  SENT_AT: 'SENT_AT',\n")
    }

    @Test
    fun inTypeScript_aTermIsItsFieldAndItsDirection_andTheEventSendsTheirNames() {
        assertHas(
            "ts/MailingScope.ts",
            "import type { MailingSort } from './MailingSort'",
            "  sort?: { field: MailingSort; descending: boolean }[]\n",
            "  first?: { field: MailingSort; descending: boolean }\n",
            "  readonly onSort = (sort: { field: MailingSort; descending: boolean }[]): void => {",
            "    bridge.setFormField(vsid, 'p.sort', " +
                "sort.map((t) => (t.descending ? t.field + ':desc' : t.field)).join(','))",
        )
    }

    @Test
    fun inKotlin_aTermIsTheFrameworksOwn_overTheGeneratedEnum() {
        assertHas(
            "kt/mailing/contract/MailingScope.kt",
            "import br.com.wdc.framework.commons.lang.SortTerm\n",
            // a term of a field this client does not know is left out
            "    val sort: List<SortTerm<MailingSort>> get() = scope.objects(\"sort\").mapNotNull { " +
                "MailingSort.of(it.string(\"field\"))?.let { f -> SortTerm(f, it.boolean(\"descending\")) } }\n",
            "    val first: SortTerm<MailingSort>? get() = scope.obj(\"first\")?.let { " +
                "MailingSort.of(it.string(\"field\"))?.let { f -> SortTerm(f, it.boolean(\"descending\")) } }\n",
            "    fun onSort(sort: List<SortTerm<MailingSort>>) {\n",
            "        bridge.setFormField(vsid, \"p.sort\", sort.joinToString(\",\") { it.wire })\n",
        )
    }
}
