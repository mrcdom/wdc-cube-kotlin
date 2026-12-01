package br.com.wdc.framework.rest.rpc

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.serialization.InputCoerceUtils
import br.com.wdc.framework.domain.codec.EntityGraph
import br.com.wdc.framework.domain.codec.ModelCodec
import br.com.wdc.framework.domain.repository.Repository
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.security.AccessRules
import br.com.wdc.framework.rest.security.BearerAuthenticator
import br.com.wdc.framework.rest.security.SimplePrincipal
import br.com.wdc.framework.rest.testing.RestTestServer
import br.com.wdc.framework.rest.testing.TestClient
import br.com.wdc.framework.rest.testing.TestResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [RepositoryRpc] without a data policy, over a repository in memory: the cap of a query, and the access the
 * application declares by `rule`, `scope` and the `sanitize*` hooks.
 */
class RepositoryRpcTest {

    class Note {
        var id: Long? = null
        var text: String? = null
        var owner: String? = null
    }

    class NoteCriteria {
        var noteId: Long? = null
        var owner: String? = null
        var projection: Note? = null
    }

    private object NoteCodec : ModelCodec<Note, NoteCriteria> {

        override fun writeEntity(out: ExtensibleObjectOutput, entity: Note, graph: EntityGraph) {
            out.beginObject()
            entity.id?.let { out.name("id").value(it) }
            entity.text?.let { out.name("text").value(it) }
            entity.owner?.let { out.name("owner").value(it) }
            out.endObject()
        }

        override fun writeEntityProjected(out: ExtensibleObjectOutput, entity: Note, projection: Note) {
            writeEntity(out, entity, EntityGraph())
        }

        override fun computeProjection(newEntity: Note, oldEntity: Note): Note {
            val projection = Note()
            if (newEntity.text != oldEntity.text) projection.text = "~"
            if (newEntity.owner != oldEntity.owner) projection.owner = "~"
            return projection
        }

        override fun readEntity(input: ExtensibleObjectInput): Note = readEntityForUpdate(input).entity

        override fun readEntityForUpdate(input: ExtensibleObjectInput): ModelCodec.UpdateData<Note> {
            val entity = Note()
            val projection = Note()
            input.beginObject()
            while (input.hasNext()) {
                when (input.nextName()) {
                    "id" -> { entity.id = InputCoerceUtils.asLong(input); projection.id = 0L }
                    "text" -> { entity.text = InputCoerceUtils.asString(input); projection.text = "~" }
                    "owner" -> { entity.owner = InputCoerceUtils.asString(input); projection.owner = "~" }
                    else -> input.skipValue()
                }
            }
            input.endObject()
            return ModelCodec.UpdateData(entity, projection)
        }

        override fun writeCriteriaFields(out: ExtensibleObjectOutput, criteria: NoteCriteria) {
            criteria.noteId?.let { out.name("noteId").value(it) }
            criteria.owner?.let { out.name("owner").value(it) }
        }

        override fun readCriteriaField(input: ExtensibleObjectInput, fieldName: String, criteria: NoteCriteria): Boolean {
            when (fieldName) {
                "noteId" -> criteria.noteId = InputCoerceUtils.asLong(input)
                "owner" -> criteria.owner = InputCoerceUtils.asString(input)
                else -> return false
            }
            return true
        }

        override fun getProjection(criteria: NoteCriteria): Note? = criteria.projection

        override fun setGeneratedId(entity: Note, id: Long) {
            entity.id = id
        }
    }

    /** Notes in memory. It does not cap its own queries: what the RPC does about the cap is the RPC's. */
    private class NoteRepository : Repository<Note, NoteCriteria, Long> {
        val rows = LinkedHashMap<Long, Note>()
        private var nextId = 1L

        fun add(owner: String, text: String): Long {
            val id = nextId++
            rows[id] = Note().apply { this.id = id; this.owner = owner; this.text = text }
            return id
        }

        private fun matching(criteria: NoteCriteria): List<Note> = rows.values.filter {
            (criteria.noteId == null || it.id == criteria.noteId) && (criteria.owner == null || it.owner == criteria.owner)
        }

        private fun copy(row: Note, projection: Note?): Note = Note().apply {
            id = row.id
            if (projection == null || projection.text != null) text = row.text
            if (projection == null || projection.owner != null) owner = row.owner
        }

        override suspend fun count(criteria: NoteCriteria): Int = matching(criteria).size

        override suspend fun fetch(criteria: NoteCriteria, offset: Int, limit: Int): List<Note> {
            val from = matching(criteria).drop(offset)
            val slice = if (limit > 0) from.take(limit) else from
            return slice.map { copy(it, criteria.projection) }
        }

        override suspend fun fetchById(id: Long, projection: Note?): Note? = rows[id]?.let { copy(it, projection) }

        override fun ownFieldsProjection(): Note = Note().apply { id = 0L; text = "~"; owner = "~" }

        override suspend fun insert(bean: Note, projection: Note?): Boolean {
            bean.id = add(owner = bean.owner ?: "nobody", text = bean.text ?: "")
            return true
        }

        override suspend fun update(newBean: Note, oldBean: Note?, projection: Note?): Boolean {
            val row = newBean.id?.let { rows[it] } ?: return false
            if (projection == null || projection.text != null) row.text = newBean.text
            if (projection == null || projection.owner != null) row.owner = newBean.owner
            return true
        }

        override suspend fun delete(criteria: NoteCriteria): Int {
            val gone = matching(criteria)
            rows.values.removeAll(gone.toSet())
            return gone.size
        }
    }

    private val repository = NoteRepository()

    private val users = mapOf(
        "t-ann" to SimplePrincipal("ann", setOf("EDITOR")),
        "t-bob" to SimplePrincipal("bob"),
    )

    private fun serve(configure: RepositoryRpc<Note, NoteCriteria, Long>.() -> Unit = {}): RestTestServer {
        val api = RestApi {
            security { authenticator = BearerAuthenticator { token -> users[token] } }
            val rpc = RepositoryRpc<Note, NoteCriteria, Long>(
                basePath = "/notes",
                codec = NoteCodec,
                repository = { repository },
                newCriteria = { NoteCriteria() },
                setProjection = { criteria, projection -> criteria.projection = projection },
                restrictToId = { criteria, id -> criteria.noteId = id },
                parseId = { it.toLongOrNull() },
                idOf = { it.id },
            )
            rpc.configure()
            rpc.register(this)
        }
        return RestTestServer(api)
    }

    private fun RestTestServer.ann(): TestClient = client().bearer("t-ann")

    private fun RestTestServer.bob(): TestClient = client().bearer("t-bob")

    private fun items(response: TestResponse) = response.json().asJsonObject["items"].asJsonArray.map { it.asJsonObject }

    // :: The cap of a query

    @Test
    fun fetch_aLimitUpToTheCapIsServed_andOneAboveItIsRefused() {
        repeat(5) { repository.add(owner = "ann", text = "n$it") }
        serve { maxLimit = 3 }.use { server ->
            val atTheCap = server.ann().post("/notes/fetch", """{"limit":3}""")
            assertEquals(200, atTheCap.status, atTheCap.body)
            assertEquals(3, items(atTheCap).size)

            val above = server.ann().post("/notes/fetch", """{"limit":4}""")
            assertEquals(400, above.status, above.body)

            val paged = server.ann().post("/notes/fetch", """{"limit":3,"offset":3}""")
            assertEquals(listOf("n3", "n4"), items(paged).map { it["text"].asString })
        }
    }

    @Test
    fun fetch_withoutALimit_isRefusedWhenItBringsMoreRowsThanTheCap_notCut() {
        repeat(3) { repository.add(owner = "ann", text = "n$it") }
        serve { maxLimit = 3 }.use { server ->
            val exactly = server.ann().post("/notes/fetch", "{}")
            assertEquals(200, exactly.status, exactly.body)
            assertEquals(3, items(exactly).size, "as many rows as the cap is still within it")

            repository.add(owner = "ann", text = "one more")
            val over = server.ann().post("/notes/fetch", "{}")
            assertEquals(400, over.status, "a cut answer would pass for the whole of it")
            assertEquals(400, server.ann().post("/notes/fetch", """{"limit":0}""").status, "a limit of zero asks for everything")
            assertEquals(2, items(server.ann().post("/notes/fetch", """{"limit":2}""")).size)
        }
        // the application may lift the cap
        serve { maxLimit = null }.use { server ->
            assertEquals(4, items(server.ann().post("/notes/fetch", "{}")).size)
        }
    }

    @Test
    fun fetchPage_thePageSizeStaysBetweenOneAndTheCap() {
        repeat(5) { repository.add(owner = "ann", text = "n$it") }
        serve { maxLimit = 3 }.use { server ->
            fun page(body: String) = server.ann().post("/notes/fetch-page", body)

            val full = page("""{"page":0,"pageSize":3}""")
            assertEquals(200, full.status, full.body)
            assertEquals(3, items(full).size)
            assertEquals(5, full.json().asJsonObject["totalItems"].asInt)
            assertEquals(listOf("n3", "n4"), items(page("""{"page":1,"pageSize":3}""")).map { it["text"].asString })
            assertEquals(1, items(page("""{"page":0,"pageSize":1}""")).size)

            assertEquals(400, page("""{"page":0,"pageSize":4}""").status)
            assertEquals(400, page("""{"page":0,"pageSize":0}""").status)
            assertEquals(400, page("""{"page":0}""").status, "a page has a size")
        }
    }

    // :: scope

    @Test
    fun scope_restrictsEveryReadTheCountAndTheDelete_toTheCallersRows() {
        val mine = repository.add(owner = "ann", text = "a1")
        repository.add(owner = "ann", text = "a2")
        val theirs = repository.add(owner = "bob", text = "b1")
        serve { scope = { criteria, request -> criteria.owner = request.principal!!.id } }.use { server ->
            assertEquals(listOf("ann", "ann"), items(server.ann().post("/notes/fetch", "{}")).map { it["owner"].asString })
            // the reach is added after the criteria is read: naming another owner does not get around it
            assertEquals(listOf("ann", "ann"), items(server.ann().post("/notes/fetch", """{"owner":"bob"}""")).map { it["owner"].asString })
            assertEquals(2, items(server.ann().post("/notes/fetch-page", """{"page":0,"pageSize":10}""")).size)
            assertEquals("""{"count":2}""", server.ann().post("/notes/count", "{}").body)

            assertEquals(200, server.ann().get("/notes/$mine").status)
            assertEquals(404, server.ann().get("/notes/$theirs").status, "out of reach reads as not there")
            assertEquals(404, server.ann().post("/notes/fetch-by-id", """{"id":$theirs}""").status)
            assertEquals("b1", server.bob().get("/notes/$theirs").json().asJsonObject["text"].asString)

            assertEquals("""{"count":2}""", server.ann().post("/notes/delete", "{}").body)
            assertEquals(listOf(theirs), repository.rows.keys.toList(), "someone else's rows are not deleted")
        }
    }

    @Test
    fun scope_anUpdateOfARowOutOfReach_isNotFound_andChangesNothing() {
        val mine = repository.add(owner = "ann", text = "a1")
        val theirs = repository.add(owner = "bob", text = "b1")
        serve { scope = { criteria, request -> criteria.owner = request.principal!!.id } }.use { server ->
            assertEquals(404, server.ann().post("/notes/update", """{"id":$theirs,"text":"taken"}""").status)
            assertEquals("b1", repository.rows[theirs]!!.text)

            assertEquals("""{"success":true}""", server.ann().post("/notes/update", """{"id":$mine,"text":"changed"}""").body)
            assertEquals("changed", repository.rows[mine]!!.text)

            assertEquals(400, server.ann().post("/notes/update", """{"text":"which one?"}""").status)
        }
        // without a scope the RPC has no reach to check: that access is the application's, by other means
        serve().use { server ->
            assertEquals(200, server.ann().post("/notes/update", """{"id":$theirs,"text":"edited"}""").status)
            assertEquals("edited", repository.rows[theirs]!!.text)
        }
    }

    // :: sanitize

    @Test
    fun sanitizeProjection_trimsWhatIsFetched_andSanitizeOutput_everyEntityThatGoesOut() {
        val id = repository.add(owner = "ann", text = "a1")
        serve {
            sanitizeProjection = { it.owner = null }
            sanitizeOutput = { it.text = it.text?.uppercase() }
        }.use { server ->
            for (body in listOf("{}", """{"projection":{"text":"~","owner":"~"}}""")) {
                val row = items(server.ann().post("/notes/fetch", body)).single()
                assertEquals("A1", row["text"].asString, body)
                assertFalse(row.has("owner"), "the owner is not fetched, asked or not: $body")
            }
            val one = server.ann().get("/notes/$id").json().asJsonObject
            assertEquals("A1", one["text"].asString)
            assertFalse(one.has("owner"))

            val inserted = server.ann().post("/notes/insert", """{"text":"new","owner":"ann"}""").json().asJsonObject
            assertTrue(inserted["success"].asBoolean)
            val newId = inserted["id"].asLong
            assertEquals("NEW", inserted["entity"].asJsonObject["text"].asString, "the entity an insert answers with goes out like any other")
            assertEquals("new", repository.rows[newId]!!.text, "what is stored is what came")
        }
    }

    // :: rule, writes

    @Test
    fun rule_decidesPerOperation_andWithWritesOff_theWriteRoutesDoNotExist() {
        serve { rule = { op -> if (op.write) AccessRules.hasRole("EDITOR") else null } }.use { server ->
            assertEquals(200, server.bob().post("/notes/fetch", "{}").status, "a read has no rule of its own")
            assertEquals(200, server.bob().post("/notes/count", "{}").status)
            for (write in listOf("insert", "update", "delete")) {
                assertEquals(403, server.bob().post("/notes/$write", """{"id":1,"text":"x"}""").status, write)
            }
            assertTrue(repository.rows.isEmpty())
            assertEquals(200, server.ann().post("/notes/insert", """{"text":"x","owner":"ann"}""").status)
            assertEquals(1, repository.rows.size)
            assertEquals(401, server.client().post("/notes/fetch", "{}").status, "and every route asks for a caller")
        }
        serve { writes = false }.use { server ->
            for (write in listOf("insert", "update", "delete")) {
                val status = server.ann().post("/notes/$write", """{"id":1,"text":"x"}""").status
                assertTrue(status == 404 || status == 405, "$write answered $status")
            }
            assertEquals(1, repository.rows.size, "nothing was written")
            assertEquals(1, items(server.ann().post("/notes/fetch", "{}")).size)
        }
    }
}
