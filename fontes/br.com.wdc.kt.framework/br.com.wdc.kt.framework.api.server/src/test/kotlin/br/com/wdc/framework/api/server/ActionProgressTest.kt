package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ActionAnswer
import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.commons.concurrent.ProgressSink
import kotlinx.coroutines.runBlocking
import kotlin.reflect.typeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/**
 * An action that reports how far it got, in the server's process: its reports reach the caller's sink, through the
 * codecs when asked, and the caller that no longer wants the answer tells the implementation. The registry refuses an
 * action and a contract that disagree on the reports, and a route under the tasks'.
 */
class ActionProgressTest {

    private var rowsDone = 0
    private var stoppedUnwanted = false

    /** What the implementation reported, as it made it. */
    private val made = ArrayList<ItemImport.Done>()

    private val registry = ApiRegistry({ DirectTransactions }, Customers).apply {
        register(ItemImport, ::ItemImportImpl)
        requireExactly(listOf(ItemImport))
    }

    private inner class ItemImportImpl(private val context: ApiContext) : ApiCall<ItemImport, Long> {
        override suspend fun run(action: ItemImport): Long {
            val progress = context.progress(action)
            val total = action.rows ?: 0
            for (row in 1..total) {
                if (!progress.wanted) {
                    stoppedUnwanted = true
                    throw ApiException(Api.Error.UNAVAILABLE)
                }
                rowsDone++
                val done = ItemImport.Done(row, total)
                made += done
                progress.report(done)
            }
            return total.toLong()
        }
    }

    private val invoker = registry.invoker()

    private fun local(throughCodecs: Boolean = false) = runnerFor(invoker, "jane", throughCodecs)

    @Test
    fun inTheSameProcess_theReportsComeInOrder() = runBlocking<Unit> {
        val reports = ArrayList<ItemImport.Done>()
        val outcome = local().run(ItemImport(3)) { reports += it }
        assertEquals(3L, outcome.imported)
        assertEquals(listOf(ItemImport.Done(1, 3), ItemImport.Done(2, 3), ItemImport.Done(3, 3)), reports)
    }

    @Test
    fun throughTheCodecs_eachReportIsACopy() = runBlocking<Unit> {
        val reports = ArrayList<ItemImport.Done>()
        local(throughCodecs = true).run(ItemImport(1)) { reports += it }
        assertEquals(made, reports)
        assertNotSame(made[0], reports[0], "it went through the codec of a report")
    }

    @Test
    fun runWithoutASink_answersAsAnyAction() = runBlocking<Unit> {
        assertEquals(2L, local().run(ItemImport(2)).imported)
        assertEquals(2, rowsDone)
    }

    @Test
    fun aSinkNoLongerWanted_tellsTheImplementation() = runBlocking<Unit> {
        val unwanted = object : ProgressSink<ItemImport.Done> {
            override fun report(value: ItemImport.Done) {}

            override val wanted: Boolean get() = false
        }
        val failure = assertFailsWith<ApiException> { local().run(ItemImport(3), unwanted) }
        assertEquals(Api.Error.UNAVAILABLE, failure.error)
        assertTrue(stoppedUnwanted)
        assertEquals(0, rowsDone)
    }

    @Test
    fun theRegistry_refusesAReportingActionWithoutReports_andARouteUnderTheTasks() {
        val silent = ApiRegistry({ DirectTransactions }, Customers).apply {
            register(Silent, { Answering(Unit) })
            register(Loud, { Answering(Unit) })
        }
        val refused = assertFailsWith<IllegalStateException> { silent.requireExactly(listOf(Silent, Loud)) }
        val message = refused.message.orEmpty()
        assertTrue("ApiAction.Reporting" in message && "$Silent" in message && "$Loud" in message, message)
        assertTrue("A route under ${Api.TASKS_ROUTE}" in message, message)
    }

    /** An action that reports, whose contract declares no reports, at a route under the tasks'. */
    class Silent : ApiAction.Reporting<Unit, Int> {
        override val contract get() = Contract

        companion object Contract : ActionContract<Silent, Unit, Unit>(
            HttpMethod.POST, "/tasks/silent", "silent", "Says nothing", answer = ActionAnswer.none(),
        ) {
            override fun write(request: ActionRequest, action: Silent) {}

            override fun read(request: ActionRequest) = Silent()

            override fun outcome(reply: ApiReply<Unit>) = Unit
        }
    }

    /** An action that does not report, whose contract declares reports. */
    class Loud : ApiAction<Unit> {
        override val contract get() = Contract

        companion object Contract : ActionContract<Loud, Unit, Unit>(
            HttpMethod.POST, "/loud", "loud", "Reports for nobody", answer = ActionAnswer.none(),
        ) {
            init {
                reports(Codecs.INT, typeOf<Int>())
            }

            override fun write(request: ActionRequest, action: Loud) {}

            override fun read(request: ActionRequest) = Loud()

            override fun outcome(reply: ApiReply<Unit>) = Unit
        }
    }
}
