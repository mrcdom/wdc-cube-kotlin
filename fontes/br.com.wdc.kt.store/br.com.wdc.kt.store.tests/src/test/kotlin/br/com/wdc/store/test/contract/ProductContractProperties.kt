package br.com.wdc.store.test.contract

import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.test.contract.ContractRun.Companion.bytes
import br.com.wdc.store.test.contract.ContractRun.Companion.text
import br.com.wdc.store.test.contract.Gen.Ref
import br.com.wdc.store.test.contract.Gen.label
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.choose
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * The product repository answers the same through the REST API as it does in process: the same generated sequence of
 * operations runs against the server's repository and then, on a new database, against the HTTP client, and every
 * answer and the final table must match.
 */
class ProductContractProperties {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-contract-product")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    @Test
    fun inProcessAndThroughRest_theRepositoryAnswersTheSame() {
        // a JUnit test returns nothing: checkAll's result stays inside
        runBlocking {
            checkAll(PropTestConfig(iterations = Gen.TRIES), operations) { ops ->
                env.resetDatabase()
                val local = run(ContractRun.local(), ProductRepository.BEAN.get(), ops)
                env.resetDatabase()
                val rest = run(ContractRun.rest(), env.productRepo, ops)
                ContractRun.assertAgree(local, rest)
            }
        }
    }

    private suspend fun run(run: ContractRun, repo: ProductRepository, operations: List<Op>): ContractRun {
        val ids = ArrayList<Long>()
        repo.fetch(ProductCriteria().withOrderBy(ProductCriteria.OrderBy.OLDEST_FIRST)).mapTo(ids) { it.id!! }
        for (op in operations) run.record(op.toString()) { op.apply(repo, ids) }
        run.record("final table") {
            repo.fetch(ProductCriteria().withOrderBy(ProductCriteria.OrderBy.OLDEST_FIRST))
                .map { render(it, ids) + " image=" + bytes(repo.fetchImage(it.id!!)) }
                .joinToString("\n    ")
        }
        return run
    }

    // :: Operations

    private sealed interface Op {
        suspend fun apply(repo: ProductRepository, ids: MutableList<Long>): String
    }

    private class Values(val name: String?, val price: Double?, val description: String?, val image: ByteArray?) {
        fun toProduct() = Product().also {
            it.name = name
            it.price = price
            it.description = description
            it.image = image
        }

        override fun toString() = "{name=${text(name)}, price=$price, description=${text(description)}, image=${bytes(image)}}"
    }

    private data class Insert(val values: Values) : Op {
        override suspend fun apply(repo: ProductRepository, ids: MutableList<Long>): String {
            val product = values.toProduct()
            val ok = repo.insert(product)
            if (ok) product.id?.let(ids::add)
            return "$ok id=${label(product.id, ids)}"
        }
    }

    private enum class UpdateMode { ONLY_VALUES, AGAINST_OLD_STATE, WITH_PROJECTION }

    private data class Update(val ref: Ref, val values: Values, val mode: UpdateMode, val mask: Int) : Op {
        override suspend fun apply(repo: ProductRepository, ids: MutableList<Long>): String {
            val id = ref.resolve(ids)
            val product = values.toProduct().also { it.id = id }
            return when (mode) {
                UpdateMode.ONLY_VALUES -> repo.update(product).toString()
                UpdateMode.AGAINST_OLD_STATE -> repo.update(product, id?.let { repo.fetchById(it, null) }).toString()
                UpdateMode.WITH_PROJECTION -> repo.update(product, null, projection(mask)).toString()
            }
        }
    }

    private class UpdateImage(val ref: Ref, val image: ByteArray) : Op {
        override suspend fun apply(repo: ProductRepository, ids: MutableList<Long>): String {
            val id = ref.resolve(ids) ?: return "no id"
            return repo.updateImage(id, image).toString()
        }

        override fun toString() = "UpdateImage[$ref, ${bytes(image)}]"
    }

    private data class Delete(val ref: Ref) : Op {
        override suspend fun apply(repo: ProductRepository, ids: MutableList<Long>): String =
            repo.delete(ProductCriteria().withProductId(ref.resolve(ids))).toString()
    }

    private data class FetchById(val ref: Ref, val mask: Int) : Op {
        override suspend fun apply(repo: ProductRepository, ids: MutableList<Long>): String {
            val id = ref.resolve(ids) ?: return "no id"
            return repo.fetchById(id, if (mask == 0) null else projection(mask))?.let { render(it, ids) } ?: "null"
        }
    }

    private data class FetchImage(val ref: Ref) : Op {
        override suspend fun apply(repo: ProductRepository, ids: MutableList<Long>): String {
            val id = ref.resolve(ids) ?: return "no id"
            return bytes(repo.fetchImage(id))
        }
    }

    private enum class Filter {
        NAME_CONTAINING, NAME_STARTING_WITH, NAME_ILIKE, NAME_LIKE, DESCRIPTION_CONTAINING, PRICE_BETWEEN, PRICE_GT, ID_NE, ID_IN
    }

    private class Search(
        val filter: Filter,
        val fragment: String?,
        val a: Double?,
        val b: Double?,
        val refs: List<Ref>,
        val order: ProductCriteria.OrderBy?,
        val offset: Int,
        val limit: Int,
    ) : Op {

        fun criteria(ids: List<Long>): ProductCriteria {
            val c = ProductCriteria().withOrderBy(order)
            when (filter) {
                Filter.NAME_CONTAINING -> c.name.containing(fragment)
                Filter.NAME_STARTING_WITH -> c.name.startingWith(fragment)
                Filter.NAME_ILIKE -> c.name.ilike(fragment)
                Filter.NAME_LIKE -> c.name.like(fragment)
                Filter.DESCRIPTION_CONTAINING -> c.description.containing(fragment)
                Filter.PRICE_BETWEEN -> c.price.between(a, b)
                Filter.PRICE_GT -> c.price.gt(a)
                Filter.ID_NE -> c.productId.ne(refs.firstOrNull()?.resolve(ids))
                Filter.ID_IN -> c.productId.isIn(refs.mapNotNull { it.resolve(ids) })
            }
            return c
        }

        override suspend fun apply(repo: ProductRepository, ids: MutableList<Long>): String {
            val found = repo.fetch(criteria(ids), offset, limit).map { render(it, ids) }
            return "count=${repo.count(criteria(ids))} $found"
        }

        override fun toString() =
            "Search[$filter text=${text(fragment)} a=$a b=$b refs=$refs order=$order offset=$offset limit=$limit]"
    }

    // :: Generators

    private val images: Arb<ByteArray?> = Arb.choose(
        4 to Arb.byteArray(Arb.int(0..24), Arb.byte()),
        1 to Arb.constant(ByteArray(0)),
        2 to Arb.constant(null),
    )

    private val values: Arb<Values> = arbitrary { Values(Gen.texts.bind(), Gen.prices.bind(), Gen.texts.bind(), images.bind()) }

    private val masks = Arb.int(0..31)

    private val bounds: Arb<Double?> = Arb.choose(
        4 to Arb.double(-10.0, 300.0).map { Math.round(it * 100) / 100.0 },
        1 to Gen.prices,
    )

    private val operation: Arb<Op> = Arb.choose(
        4 to values.map { Insert(it) },
        4 to arbitrary { Update(Gen.refs.bind(), values.bind(), Arb.enum<UpdateMode>().bind(), masks.bind()) },
        2 to arbitrary { UpdateImage(Gen.refs.bind(), Arb.byteArray(Arb.int(0..24), Arb.byte()).bind()) },
        1 to Gen.refs.map { Delete(it) },
        2 to arbitrary { FetchById(Gen.refs.bind(), masks.bind()) },
        1 to Gen.refs.map { FetchImage(it) },
        3 to arbitrary {
            Search(
                Arb.enum<Filter>().bind(), Gen.texts.bind(), bounds.bind(), bounds.bind(),
                Arb.list(Gen.refs, 0..3).bind(), Gen.orderOrNone<ProductCriteria.OrderBy>().bind(),
                Gen.offsets.bind(), Gen.limits.bind(),
            )
        },
    )

    private val operations: Arb<List<Op>> = Arb.list(operation, 1..12)
}

/** The fields a projection marks: bit 0 id, 1 name, 2 price, 3 description, 4 image. */
private fun projection(mask: Int): Product {
    val pv = ProjectionValues
    return Product().also {
        it.id = if (mask and 1 != 0) pv.i64 else null
        it.name = if (mask and 2 != 0) pv.str else null
        it.price = if (mask and 4 != 0) pv.f64 else null
        it.description = if (mask and 8 != 0) pv.str else null
        it.image = if (mask and 16 != 0) pv.bin else null
    }
}

private fun render(p: Product, ids: List<Long>): String =
    "Product{id=${label(p.id, ids)}, name=${text(p.name)}, price=${p.price}, description=${text(p.description)}, image=${bytes(p.image)}}"
