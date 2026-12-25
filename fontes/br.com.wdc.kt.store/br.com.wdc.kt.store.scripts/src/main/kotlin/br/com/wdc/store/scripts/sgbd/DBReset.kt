package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.api.security.PasswordVerifiers
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.persistence.StoreRepositoryBootstrap
import br.com.wdc.store.persistence.repository.product.ProductImageCache
import br.com.wdc.store.persistence.scheme.tables.references.EN_PURCHASEITEM
import java.math.BigDecimal
import java.sql.Connection
import java.sql.SQLException
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.time.Instant

object DBReset {

    @JvmField var ADMIN_ID: Long = 0
    @JvmField var JOHN_DOE_ID: Long = 0
    @JvmField var JANE_ROE_ID: Long = 0

    @JvmField var COFFEE_MAKER_ID: Long = 0
    @JvmField var WILSON_BALL_ID: Long = 0
    @JvmField var THREAD_SEAL_TAPE_ID: Long = 0
    @JvmField var FLASH_DRIVE_2GB_ID: Long = 0

    @JvmField var ADMIN_FIRST_PURCHASE_ID: Long = 0
    @JvmField var ADMIN_FIRST_PURCHASE_ITEM0_ID: Long = 0

    @JvmField var ADMIN_SECOND_PURCHASE_ID: Long = 0
    @JvmField var ADMIN_SECOND_PURCHASE_ITEM0_ID: Long = 0
    @JvmField var ADMIN_SECOND_PURCHASE_ITEM1_ID: Long = 0

    /**
     * The tables a reset empties, in the order it does: what references a table goes before it.
     *
     * A reset gives back the demo as it starts, and that is more than its rows: whoever was waiting after wrong
     * passwords would go on waiting for a user that was just made anew, and a challenge handed out before the reset
     * would still be answerable after it. So what signing in leaves behind goes too.
     */
    @JvmField
    val CLEARED_TABLES: List<String> = listOf(
        // nothing references these two, and they reference nothing: failed sign-ins and challenges are kept by login name
        "EN_LOGIN_FAILURE",
        "EN_AUTH_NONCE",
        // sessions and secrets reference the user: without clearing them first, the seed fails after any login
        "EN_USER_SESSION",
        "EN_PERSISTENT_LOGIN",
        "EN_USER_INTENT_SECRET",
        "EN_PURCHASEITEM",
        "EN_PURCHASE",
        "EN_PRODUCT",
        "EN_USER",
    )

    /**
     * The tables a reset leaves as they are. The migration log says what was already done to the schema, not to the
     * data: emptied, every migration would run again on tables that are already in their last form.
     */
    @JvmField
    val KEPT_TABLES: List<String> = listOf("EN_MIGRATION_LOG")

    /**
     * Empties [CLEARED_TABLES] and writes the demo data through the repositories, over [c] ([StoreRepositoryBootstrap.overConnection]):
     * the rows go through the same rules as the application's (the password's verifier, the login's key, the
     * description's sanitizing), and a change of the schema needs no SQL of its own here.
     */
    @Throws(SQLException::class)
    fun run(c: Connection) {
        for (tbName in CLEARED_TABLES) {
            c.createStatement().use { stmt ->
                stmt.execute("DELETE FROM $tbName")
            }
        }

        // the images this instance and the others read are of the products just deleted
        ProductImageCache.changedAll()
        StoreRepositoryBootstrap.overConnection(c, DBCreate.detectDialect(c)) { repositories -> seed(c, repositories) }
    }

    private suspend fun seed(c: Connection, repositories: StoreRepositoryBootstrap.SeedRepositories) {
        var id: Long

        // Users
        id = 1
        addUser(repositories, id.also { ADMIN_ID = it; id++ }, "admin", "admin", "John Smith", "ADMIN")
        addUser(repositories, id.also { JOHN_DOE_ID = it; id++ }, "jdoe", "jdoe", "John Doe", "CUSTOMER")
        addUser(repositories, id.also { JANE_ROE_ID = it; id++ }, "jroe", "jroe", "Jane Roe", "CUSTOMER")
        restartSequence(c, "SQ_USER", id)

        // Products
        id = 1
        addProduct(repositories, id.also { COFFEE_MAKER_ID = it; id++ }, "Italian Design Coffee Maker", 199.99,
            "<ul>" +
                "<li>Makes up to 30 cups (50 ml each) or 24 cups (62 ml each)</li>" +
                "<li>Drip-stop system</li>" +
                "<li>Includes a removable permanent filter and a measuring spoon</li>" +
                "<li>Works with paper filters</li>" +
                "<li>Water reservoir with level markings</li>" +
                "<li>Illuminated on/off switch</li>" +
                "<li>Easy to clean</li>" +
                "<li>Parts are dishwasher-safe (except the motor base)</li>" +
                "<li>Power: 1000 W - equivalent to 1 kWh (kilowatt-hour).</li>" +
                "</ul>",
            "images/coffee-maker.png"
        )

        addProduct(repositories, id.also { WILSON_BALL_ID = it; id++ }, "Wilson Ball", 45.30,
            "<ul>" +
                "<li>Wilson ball, official size and weight.</li>" +
                "<li>Warranty: covers manufacturing defects.</li>" +
                "<li>Origin: imported.</li>" +
                "</ul>",
            "images/wilson-ball.png"
        )

        addProduct(repositories, id.also { THREAD_SEAL_TAPE_ID = it; id++ }, "Thread Seal Tape", 2.67,
            "<ul>" +
                "<li>Brand: Tigre.</li>" +
                "<li>Size: 18 mm x 10 m.</li>" +
                "<li>Material: Teflon.</li>" +
                "<li>Use: sealing threaded joints.</li>" +
                "</ul>",
            "images/thread-seal-tape.png"
        )

        addProduct(repositories, id.also { FLASH_DRIVE_2GB_ID = it; id++ }, "2GB Flash Drive", 16.0,
            "Ideal for carrying data files, audio, video, " +
                "photos and much more. The best value for storing and transferring information. Portable, " +
                "easy to use and super light, it keeps your data safe, has an activity LED and " +
                "is drop-resistant. A flash drive with 2 GB of storage: convenience " +
                "and quality for your files!",
            "images/flash-drive-2gb.png"
        )

        restartSequence(c, "SQ_PRODUCT", id)

        // Purchases, each with its items
        id = 1
        ADMIN_FIRST_PURCHASE_ID = id++
        ADMIN_FIRST_PURCHASE_ITEM0_ID = 1
        addPurchase(repositories, ADMIN_FIRST_PURCHASE_ID, ADMIN_ID, intArrayOf(2010, 1, 1, 14, 30),
            item(ADMIN_FIRST_PURCHASE_ITEM0_ID, COFFEE_MAKER_ID, 1, 200.0))

        ADMIN_SECOND_PURCHASE_ID = id++
        ADMIN_SECOND_PURCHASE_ITEM0_ID = 2
        ADMIN_SECOND_PURCHASE_ITEM1_ID = 3
        addPurchase(repositories, ADMIN_SECOND_PURCHASE_ID, ADMIN_ID, intArrayOf(2011, 4, 3, 9, 15),
            item(ADMIN_SECOND_PURCHASE_ITEM0_ID, WILSON_BALL_ID, 1, 45.30),
            item(ADMIN_SECOND_PURCHASE_ITEM1_ID, THREAD_SEAL_TAPE_ID, 1, 2.67))
        restartSequence(c, "SQ_PURCHASE", id)
        restartSequence(c, "SQ_PURCHASEITEM", 4)
    }

    private fun restartSequence(c: Connection, name: String, value: Long) {
        c.createStatement().use { stmt -> stmt.execute("ALTER SEQUENCE $name RESTART WITH $value") }
    }

    private suspend fun addUser(repositories: StoreRepositoryBootstrap.SeedRepositories, id: Long, userName: String, password: String?, name: String, roles: String) {
        val user = User().also {
            it.id = id
            it.userName = userName
            it.password = password?.takeIf { p -> p.isNotBlank() }?.let(PasswordVerifiers::fromPassword)
            it.name = name
            it.roles = roles
        }
        check(repositories.users.insert(user)) { "the seed's user $userName did not go in" }
    }

    private suspend fun addProduct(repositories: StoreRepositoryBootstrap.SeedRepositories, id: Long, name: String, price: Double, description: String, image: String?) {
        val product = Product().also {
            it.id = id
            it.name = name
            it.price = price
            it.description = description
            it.image = image?.let { path -> DBReset::class.java.getResourceAsStream("/META-INF/$path") }?.use { stream -> stream.readAllBytes() }
        }
        check(repositories.products.insert(product)) { "the seed's product $name did not go in" }
    }

    private fun item(id: Long, productId: Long, amount: Int, price: Double): PurchaseItem = PurchaseItem().also {
        it.id = id
        it.product = Product().also { product -> product.id = productId }
        it.amount = amount
        it.price = price
    }

    /** [date] is the purchase instant in UTC — the column's convention, which stores no time zone. */
    private suspend fun addPurchase(repositories: StoreRepositoryBootstrap.SeedRepositories, id: Long, userId: Long, date: IntArray, vararg items: PurchaseItem) {
        val buyDate = LocalDateTime.of(date[0], date[1], date[2], date.getOrElse(3) { 0 }, date.getOrElse(4) { 0 })
        val paid = items.map { checkNotNull(it.price) }
        val purchase = Purchase().also {
            it.id = id
            it.user = User().also { user -> user.id = userId }
            it.buyDate = Instant.fromEpochSeconds(buyDate.toEpochSecond(ZoneOffset.UTC))
            it.items = items.toMutableList()
        }
        check(repositories.purchases.insert(purchase)) { "the seed's purchase $id did not go in" }

        // the seed's purchases are history, paid at prices the catalog no longer has. The repository prices an item
        // at the product's current price, as for any new one; the price paid back then is written here, as data
        for ((index, item) in items.withIndex()) {
            val updated = repositories.dsl.update(EN_PURCHASEITEM)
                .set(EN_PURCHASEITEM.PRICE, BigDecimal.valueOf(paid[index]))
                .where(EN_PURCHASEITEM.ID.eq(item.id))
                .execute()
            check(updated == 1) { "the seed's item ${item.id} did not take the price paid" }
        }
    }
}
