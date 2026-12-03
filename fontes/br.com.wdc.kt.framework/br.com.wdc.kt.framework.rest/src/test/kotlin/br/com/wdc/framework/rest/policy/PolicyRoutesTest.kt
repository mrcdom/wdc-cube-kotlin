package br.com.wdc.framework.rest.policy

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.domain.codec.EntityGraph
import br.com.wdc.framework.domain.codec.ModelCodec
import br.com.wdc.framework.domain.repository.Repository
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.rpc.RepositoryRpc
import br.com.wdc.framework.rest.security.BearerAuthenticator
import br.com.wdc.framework.rest.security.SimplePrincipal
import br.com.wdc.framework.rest.testing.RestTestServer
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The routes of a [RepositoryRpc] with a data policy, in an API with security: to the policy, a caller with no
 * principal is "security is off" and gets everything, so the routes themselves must turn an anonymous caller away —
 * also where the application declared the path public.
 */
class PolicyRoutesTest {

    private object CustomerCodec : ModelCodec<Customer, CustomerCriteria> {
        override fun writeEntity(out: ExtensibleObjectOutput, entity: Customer, graph: EntityGraph) {
            out.beginObject()
            entity.id?.let { out.name("id").value(it) }
            entity.name?.let { out.name("name").value(it) }
            out.endObject()
        }

        override fun writeEntityProjected(out: ExtensibleObjectOutput, entity: Customer, projection: Customer) =
            writeEntity(out, entity, EntityGraph())

        override fun computeProjection(newEntity: Customer, oldEntity: Customer): Customer = Customer()

        override fun readEntity(input: ExtensibleObjectInput): Customer = readEntityForUpdate(input).entity

        override fun readEntityForUpdate(input: ExtensibleObjectInput): ModelCodec.UpdateData<Customer> {
            input.skipValue()
            return ModelCodec.UpdateData(Customer(), Customer())
        }

        override fun writeCriteriaFields(out: ExtensibleObjectOutput, criteria: CustomerCriteria) = Unit

        override fun readCriteriaField(input: ExtensibleObjectInput, fieldName: String, criteria: CustomerCriteria): Boolean = false

        override fun getProjection(criteria: CustomerCriteria): Customer? = criteria.projection

        override fun setGeneratedId(entity: Customer, id: Long) {
            entity.id = id
        }
    }

    /** Three customers, whatever is asked: what the caller gets of them is the policy's and the routes'. */
    private object Customers : Repository<Customer, CustomerCriteria, Long> {
        var deletes = 0
        private fun all() = (1L..3L).map { Customer().apply { id = it; name = "Customer $it" } }
        override suspend fun count(criteria: CustomerCriteria): Int = 3
        override suspend fun fetch(criteria: CustomerCriteria, offset: Int, limit: Int): List<Customer> = all()
        override suspend fun fetchById(id: Long, projection: Customer?): Customer? = all().firstOrNull { it.id == id }
        override fun ownFieldsProjection(): Customer = Customer().apply { name = "~" }
        override suspend fun insert(bean: Customer, projection: Customer?): Boolean = true
        override suspend fun update(newBean: Customer, oldBean: Customer?, projection: Customer?): Boolean = true
        override suspend fun delete(criteria: CustomerCriteria): Int = 3.also { deletes++ }
    }

    private fun serve(): RestTestServer {
        val api = RestApi {
            security {
                authenticator = BearerAuthenticator { token -> if (token == "t-admin") SimplePrincipal("1", setOf("ADMIN")) else null }
                // a pattern written for something else that happens to cover the RPC
                permitAll("/customers/**")
            }
            val rpc = RepositoryRpc<Customer, CustomerCriteria, Long>(
                basePath = "/customers",
                codec = CustomerCodec,
                repository = { Customers },
                newCriteria = { CustomerCriteria() },
                setProjection = { criteria, projection -> criteria.withProjection(projection) },
                restrictToId = { criteria, id -> criteria.customerId.eq(id) },
                parseId = { it.toLongOrNull() },
                idOf = { it.id },
            )
            rpc.policy = CUSTOMER_POLICY
            rpc.register(this)
        }
        return RestTestServer(api)
    }

    @Test
    fun anAnonymousCaller_ofAnApiWithSecurity_isTurnedAway_evenOnAPathDeclaredPublic() {
        serve().use { server ->
            assertEquals(401, server.client().post("/customers/count", "{}").status)
            assertEquals(401, server.client().post("/customers/fetch", "{}").status)
            assertEquals(401, server.client().post("/customers/delete", "{}").status)
            assertEquals(401, server.client().get("/customers/1").status)
            assertEquals(0, Customers.deletes)

            // and whoever signs in is answered by the policy
            assertEquals(200, server.client().bearer("t-admin").post("/customers/count", "{}").status)
        }
    }

    /** A route of the application's own that asks the policy itself, public by mistake. */
    private fun ownRoute(secured: Boolean): RestTestServer = RestTestServer(
        RestApi {
            if (secured) {
                security {
                    authenticator = BearerAuthenticator { token -> if (token == "t-admin") SimplePrincipal("1", setOf("ADMIN")) else null }
                    permitAll("/report")
                }
            }
            post("/report") { call ->
                call.accessTo(CUSTOMER_POLICY)
                "answered"
            }
        },
    )

    @Test
    fun aRouteThatAsksThePolicy_withNobodyBehindTheCall_isRefused_inAnApiWithSecurity() {
        ownRoute(secured = true).use { server ->
            // public by its URL, but the policy is not "security is off" for an anonymous caller: refused
            assertEquals(403, server.client().post("/report", "{}").status)
            assertEquals(200, server.client().bearer("t-admin").post("/report", "{}").status)
        }
        // in an API without security, everything: the access asked by name
        ownRoute(secured = false).use { server ->
            val answer = server.client().post("/report", "{}")
            assertEquals(200, answer.status)
            assertEquals("answered", answer.body)
        }
    }
}
