// Generated from br.com.wdc.kt.store.i18n/catalog/<language>/*.json by ./gradlew :store-scripts:generateMessages: do not edit.
package br.com.wdc.store.i18n

/** The languages of the catalogs. [Default] is en-US. */
enum class Language(val tag: String) {
    EN_US("en-US"),
    PT_BR("pt-BR"),
    ;

    companion object {
        val Default: Language = EN_US

        /** The language of the catalog's own tag (`pt-BR`); `null` for any other. */
        fun of(tag: String?): Language? = entries.firstOrNull { it.tag == tag }

        /**
         * The catalog's language for a platform's tag (`pt-BR`, `pt_BR`, `pt`): the same tag,
         * else the same language, else [Default].
         */
        fun match(tag: String?): Language {
            val wanted = tag?.replace('_', '-')?.lowercase() ?: return Default
            return entries.firstOrNull { it.tag.lowercase() == wanted }
                ?: entries.firstOrNull { it.tag.substringBefore('-').lowercase() == wanted.substringBefore('-') }
                ?: Default
        }
    }
}

/** The keys of the catalogs. */
object MessageKeys {
    const val AlertOk = "alert.ok"
    const val AlertTitle = "alert.title"
    const val ApiErrorApiForbidden = "apiError.api.forbidden"
    const val ApiErrorApiInProgress = "apiError.api.inProgress"
    const val ApiErrorApiInternal = "apiError.api.internal"
    const val ApiErrorApiInvalidInput = "apiError.api.invalidInput"
    const val ApiErrorApiMethodNotAllowed = "apiError.api.methodNotAllowed"
    const val ApiErrorApiNotFound = "apiError.api.notFound"
    const val ApiErrorApiSessionExpired = "apiError.api.sessionExpired"
    const val ApiErrorApiTooManyRequests = "apiError.api.tooManyRequests"
    const val ApiErrorApiUnavailable = "apiError.api.unavailable"
    const val ApiErrorProductInvalidImage = "apiError.product.invalidImage"
    const val ApiErrorProductInvalidPrice = "apiError.product.invalidPrice"
    const val ApiErrorProductNotFound = "apiError.product.notFound"
    const val ApiErrorPurchaseInvalidItem = "apiError.purchase.invalidItem"
    const val ApiErrorPurchaseNotFound = "apiError.purchase.notFound"
    const val ApiErrorPurchaseProductNotFound = "apiError.purchase.productNotFound"
    const val ApiErrorSessionInvalidCredentials = "apiError.session.invalidCredentials"
    const val AppByWedocode = "app.byWedocode"
    const val AppName = "app.name"
    const val AppStore = "app.store"
    const val AppTagline = "app.tagline"
    const val CartCheckout = "cart.checkout"
    const val CartContinueShopping = "cart.continueShopping"
    const val CartEmpty = "cart.empty"
    const val CartEmptyHint = "cart.emptyHint"
    const val CartItemPriceTimesQuantity = "cart.itemPriceTimesQuantity"
    const val CartQuantity = "cart.quantity"
    const val CartRemove = "cart.remove"
    const val CartRemoveQuestion = "cart.removeQuestion"
    const val CartSubtitle = "cart.subtitle"
    const val CartTitle = "cart.title"
    const val CartTotal = "cart.total"
    const val CartViewProducts = "cart.viewProducts"
    const val ConnectionInsecurePage = "connection.insecurePage"
    const val ConnectionNotConnected = "connection.notConnected"
    const val ConnectionOutdatedApp = "connection.outdatedApp"
    const val ConnectionOutdatedPage = "connection.outdatedPage"
    const val ConnectionReconnectingInMinutes = "connection.reconnectingInMinutes"
    const val ConnectionReconnectingInSeconds = "connection.reconnectingInSeconds"
    const val ConnectionReconnectingNow = "connection.reconnectingNow"
    const val ConnectionReplacedApp = "connection.replacedApp"
    const val ConnectionReplacedPage = "connection.replacedPage"
    const val ConnectionRetryNow = "connection.retryNow"
    const val ConnectionUriNotReachable = "connection.uriNotReachable"
    const val DialogAlertTitleError = "dialog.alertTitleError"
    const val DialogAlertTitleInfo = "dialog.alertTitleInfo"
    const val DialogAlertTitleSuccess = "dialog.alertTitleSuccess"
    const val DialogAlertTitleWarning = "dialog.alertTitleWarning"
    const val DialogClose = "dialog.close"
    const val DialogConfirmTitle = "dialog.confirmTitle"
    const val DialogNo = "dialog.no"
    const val DialogYes = "dialog.yes"
    const val ErrorAccessDenied = "error.accessDenied"
    const val ErrorCartEmptyPurchase = "error.cart.emptyPurchase"
    const val ErrorCartPricesChanged = "error.cart.pricesChanged"
    const val ErrorCartProductNotFound = "error.cart.productNotFound"
    const val ErrorCartQuantityAboveMaximum = "error.cart.quantityAboveMaximum"
    const val ErrorCartQuantityAtLeastOne = "error.cart.quantityAtLeastOne"
    const val ErrorCartQuantityBelowOne = "error.cart.quantityBelowOne"
    const val ErrorCartQuantityMalformed = "error.cart.quantityMalformed"
    const val ErrorCartUnavailable = "error.cart.unavailable"
    const val ErrorConnection = "error.connection"
    const val ErrorDatabaseOffline = "error.databaseOffline"
    const val ErrorHomeProductNotFound = "error.home.productNotFound"
    const val ErrorHomeProductRequired = "error.home.productRequired"
    const val ErrorHomeReceiptNotFound = "error.home.receiptNotFound"
    const val ErrorHomeReceiptRequired = "error.home.receiptRequired"
    const val ErrorNotANumber = "error.notANumber"
    const val ErrorProductImageInvalid = "error.product.imageInvalid"
    const val ErrorProductPriceMalformed = "error.product.priceMalformed"
    const val ErrorSigninSessionEnded = "error.signin.sessionEnded"
    const val ErrorSigninTooMany = "error.signin.tooMany"
    const val ErrorSigninTooManySeconds = "error.signin.tooManySeconds"
    const val ErrorSigninUnrecognized = "error.signin.unrecognized"
    const val ErrorUnexpected = "error.unexpected"
    const val ErrorUnexpectedWithCause = "error.unexpectedWithCause"
    const val FormatDate = "format.date"
    const val FormatDateTime = "format.dateTime"
    const val FormatDateUnavailable = "format.dateUnavailable"
    const val FormatDecimalSeparator = "format.decimalSeparator"
    const val FormatGroupSeparator = "format.groupSeparator"
    const val HomeCart = "home.cart"
    const val HomeGreeting = "home.greeting"
    const val HomeHistory = "home.history"
    const val HomeHistoryHint = "home.historyHint"
    const val HomeItemCountOne = "home.itemCountOne"
    const val HomeItemCountOther = "home.itemCountOther"
    const val HomeLoadingProducts = "home.loadingProducts"
    const val HomeMissingContent = "home.missingContent"
    const val HomeNoProducts = "home.noProducts"
    const val HomeNoPurchases = "home.noPurchases"
    const val HomePageOf = "home.pageOf"
    const val HomeProducts = "home.products"
    const val HomeSignOut = "home.signOut"
    const val HomeSignOutQuestion = "home.signOutQuestion"
    const val HomeWelcome = "home.welcome"
    const val LandingIntro = "landing.intro"
    const val LandingListError = "landing.listError"
    const val LandingNoContexts = "landing.noContexts"
    const val LandingNoDescription = "landing.noDescription"
    const val LandingTitle = "landing.title"
    const val LoginDemoAccess = "login.demoAccess"
    const val LoginFeatureFastDelivery = "login.featureFastDelivery"
    const val LoginFeatureReturns = "login.featureReturns"
    const val LoginFeatureSecureCheckout = "login.featureSecureCheckout"
    const val LoginPassword = "login.password"
    const val LoginPasswordPlaceholder = "login.passwordPlaceholder"
    const val LoginSignIn = "login.signIn"
    const val LoginSigningIn = "login.signingIn"
    const val LoginSubtitle = "login.subtitle"
    const val LoginUsername = "login.username"
    const val LoginUsernamePlaceholder = "login.usernamePlaceholder"
    const val LoginWelcome = "login.welcome"
    const val ProductAddToCart = "product.addToCart"
    const val ProductBack = "product.back"
    const val ProductChangeImage = "product.changeImage"
    const val ProductChangePrice = "product.changePrice"
    const val ProductChangePriceQuestion = "product.changePriceQuestion"
    const val ProductImageChanged = "product.imageChanged"
    const val ProductImageChecking = "product.imageChecking"
    const val ProductImageReading = "product.imageReading"
    const val ProductImageSaving = "product.imageSaving"
    const val ProductLoading = "product.loading"
    const val ProductNewPrice = "product.newPrice"
    const val ProductNoDescription = "product.noDescription"
    const val ProductPriceChanged = "product.priceChanged"
    const val QuantityDecrease = "quantity.decrease"
    const val QuantityIncrease = "quantity.increase"
    const val ReceiptBackToProducts = "receipt.backToProducts"
    const val ReceiptCompleted = "receipt.completed"
    const val ReceiptDate = "receipt.date"
    const val ReceiptDownload = "receipt.download"
    const val ReceiptFileTitle = "receipt.fileTitle"
    const val ReceiptItem = "receipt.item"
    const val ReceiptPrice = "receipt.price"
    const val ReceiptQuantity = "receipt.quantity"
    const val ReceiptQuantityTimes = "receipt.quantityTimes"
    const val ReceiptTitle = "receipt.title"
    const val ReceiptTotal = "receipt.total"
}

/** OK */
fun Messages.alertOk(): String = text(MessageKeys.AlertOk)

/** Warning! */
fun Messages.alertTitle(): String = text(MessageKeys.AlertTitle)

/** You may not do this. */
fun Messages.apiErrorApiForbidden(): String = text(MessageKeys.ApiErrorApiForbidden)

/** This request is still being carried out. Try again in a moment. */
fun Messages.apiErrorApiInProgress(): String = text(MessageKeys.ApiErrorApiInProgress)

/** Something went wrong on the server. */
fun Messages.apiErrorApiInternal(): String = text(MessageKeys.ApiErrorApiInternal)

/** The request has an invalid value. */
fun Messages.apiErrorApiInvalidInput(): String = text(MessageKeys.ApiErrorApiInvalidInput)

/** The server does not take this request this way. */
fun Messages.apiErrorApiMethodNotAllowed(): String = text(MessageKeys.ApiErrorApiMethodNotAllowed)

/** The server does not know this request. */
fun Messages.apiErrorApiNotFound(): String = text(MessageKeys.ApiErrorApiNotFound)

/** Your session ended. Sign in again to continue. */
fun Messages.apiErrorApiSessionExpired(): String = text(MessageKeys.ApiErrorApiSessionExpired)

/** Too many requests. Wait a moment and try again. */
fun Messages.apiErrorApiTooManyRequests(): String = text(MessageKeys.ApiErrorApiTooManyRequests)

/** The service is unavailable now. Try again in a moment. */
fun Messages.apiErrorApiUnavailable(): String = text(MessageKeys.ApiErrorApiUnavailable)

/** The image must be a PNG or a JPEG of at most 2 MB. */
fun Messages.apiErrorProductInvalidImage(): String = text(MessageKeys.ApiErrorProductInvalidImage)

/** The price must be more than zero, at most one million dollars, in whole cents. */
fun Messages.apiErrorProductInvalidPrice(): String = text(MessageKeys.ApiErrorProductInvalidPrice)

/** This product does not exist. */
fun Messages.apiErrorProductNotFound(): String = text(MessageKeys.ApiErrorProductNotFound)

/** A purchase has 1 to 1000 lines, each with a product and a quantity of at least 1. */
fun Messages.apiErrorPurchaseInvalidItem(): String = text(MessageKeys.ApiErrorPurchaseInvalidItem)

/** This purchase was not found. */
fun Messages.apiErrorPurchaseNotFound(): String = text(MessageKeys.ApiErrorPurchaseNotFound)

/** A product of the purchase does not exist. */
fun Messages.apiErrorPurchaseProductNotFound(): String = text(MessageKeys.ApiErrorPurchaseProductNotFound)

/** The user name or the password is wrong. */
fun Messages.apiErrorSessionInvalidCredentials(): String = text(MessageKeys.ApiErrorSessionInvalidCredentials)

/** By WeDoCode */
fun Messages.appByWedocode(): String = text(MessageKeys.AppByWedocode)

/** WDC Store */
fun Messages.appName(): String = text(MessageKeys.AppName)

/** Store */
fun Messages.appStore(): String = text(MessageKeys.AppStore)

/** Your trusted online store. */
fun Messages.appTagline(): String = text(MessageKeys.AppTagline)

/** Checkout */
fun Messages.cartCheckout(): String = text(MessageKeys.CartCheckout)

/** Continue shopping */
fun Messages.cartContinueShopping(): String = text(MessageKeys.CartContinueShopping)

/** Your cart is empty */
fun Messages.cartEmpty(): String = text(MessageKeys.CartEmpty)

/** Add products to get started */
fun Messages.cartEmptyHint(): String = text(MessageKeys.CartEmptyHint)

/** {price} × {quantity,number} */
fun Messages.cartItemPriceTimesQuantity(price: Any?, quantity: Number): String = text(MessageKeys.CartItemPriceTimesQuantity, "price" to price, "quantity" to quantity)

/** Qty: */
fun Messages.cartQuantity(): String = text(MessageKeys.CartQuantity)

/** Remove */
fun Messages.cartRemove(): String = text(MessageKeys.CartRemove)

/** Remove {product} from the cart? */
fun Messages.cartRemoveQuestion(product: Any?): String = text(MessageKeys.CartRemoveQuestion, "product" to product)

/** Your selected products */
fun Messages.cartSubtitle(): String = text(MessageKeys.CartSubtitle)

/** Cart */
fun Messages.cartTitle(): String = text(MessageKeys.CartTitle)

/** Total: */
fun Messages.cartTotal(): String = text(MessageKeys.CartTotal)

/** View products */
fun Messages.cartViewProducts(): String = text(MessageKeys.CartViewProducts)

/** This page needs a secure connection (HTTPS) to work. */
fun Messages.connectionInsecurePage(): String = text(MessageKeys.ConnectionInsecurePage)

/** Not connected. */
fun Messages.connectionNotConnected(): String = text(MessageKeys.ConnectionNotConnected)

/** This app is out of date. Please update it to connect to the server. */
fun Messages.connectionOutdatedApp(): String = text(MessageKeys.ConnectionOutdatedApp)

/** This page is out of date. Reload it to continue. */
fun Messages.connectionOutdatedPage(): String = text(MessageKeys.ConnectionOutdatedPage)

/** Reconnecting in {minutes,number}m {seconds,number}s... */
fun Messages.connectionReconnectingInMinutes(minutes: Number, seconds: Number): String = text(MessageKeys.ConnectionReconnectingInMinutes, "minutes" to minutes, "seconds" to seconds)

/** Reconnecting in {seconds,number}s... */
fun Messages.connectionReconnectingInSeconds(seconds: Number): String = text(MessageKeys.ConnectionReconnectingInSeconds, "seconds" to seconds)

/** Reconnecting now... */
fun Messages.connectionReconnectingNow(): String = text(MessageKeys.ConnectionReconnectingNow)

/** This session was opened somewhere else. Restart the app to continue here. */
fun Messages.connectionReplacedApp(): String = text(MessageKeys.ConnectionReplacedApp)

/** This page was opened in another tab or window. Reload it to continue here. */
fun Messages.connectionReplacedPage(): String = text(MessageKeys.ConnectionReplacedPage)

/** Retry now */
fun Messages.connectionRetryNow(): String = text(MessageKeys.ConnectionRetryNow)

/** The URI {uri} is not reachable */
fun Messages.connectionUriNotReachable(uri: Any?): String = text(MessageKeys.ConnectionUriNotReachable, "uri" to uri)

/** Something went wrong */
fun Messages.dialogAlertTitleError(): String = text(MessageKeys.DialogAlertTitleError)

/** Information */
fun Messages.dialogAlertTitleInfo(): String = text(MessageKeys.DialogAlertTitleInfo)

/** Done */
fun Messages.dialogAlertTitleSuccess(): String = text(MessageKeys.DialogAlertTitleSuccess)

/** Attention */
fun Messages.dialogAlertTitleWarning(): String = text(MessageKeys.DialogAlertTitleWarning)

/** OK */
fun Messages.dialogClose(): String = text(MessageKeys.DialogClose)

/** Please confirm */
fun Messages.dialogConfirmTitle(): String = text(MessageKeys.DialogConfirmTitle)

/** No */
fun Messages.dialogNo(): String = text(MessageKeys.DialogNo)

/** Yes */
fun Messages.dialogYes(): String = text(MessageKeys.DialogYes)

/** Access denied: {reason} */
fun Messages.errorAccessDenied(reason: Any?): String = text(MessageKeys.ErrorAccessDenied, "reason" to reason)

/** The cart must have at least one item to complete a purchase. */
fun Messages.errorCartEmptyPurchase(): String = text(MessageKeys.ErrorCartEmptyPurchase)

/** The prices have changed. Check the new total and buy again to confirm. */
fun Messages.errorCartPricesChanged(): String = text(MessageKeys.ErrorCartPricesChanged)

/** Product not found in the database. */
fun Messages.errorCartProductNotFound(): String = text(MessageKeys.ErrorCartProductNotFound)

/** A cart holds at most {max,number} of each product: the quantity was kept at that. */
fun Messages.errorCartQuantityAboveMaximum(max: Number): String = text(MessageKeys.ErrorCartQuantityAboveMaximum, "max" to max)

/** The quantity of items in the cart must be at least 1 (one). */
fun Messages.errorCartQuantityAtLeastOne(): String = text(MessageKeys.ErrorCartQuantityAtLeastOne)

/** Some products have a quantity of less than one item. Unable to purchase. */
fun Messages.errorCartQuantityBelowOne(): String = text(MessageKeys.ErrorCartQuantityBelowOne)

/** The quantity value is malformed. */
fun Messages.errorCartQuantityMalformed(): String = text(MessageKeys.ErrorCartQuantityMalformed)

/** Cart unavailable. Please wait a moment and try again. */
fun Messages.errorCartUnavailable(): String = text(MessageKeys.ErrorCartUnavailable)

/** Could not reach the server. Check your connection. */
fun Messages.errorConnection(): String = text(MessageKeys.ErrorConnection)

/** The database is offline. Please wait a moment and try again. */
fun Messages.errorDatabaseOffline(): String = text(MessageKeys.ErrorDatabaseOffline)

/** Product code not found. */
fun Messages.errorHomeProductNotFound(): String = text(MessageKeys.ErrorHomeProductNotFound)

/** Product code is a required argument. */
fun Messages.errorHomeProductRequired(): String = text(MessageKeys.ErrorHomeProductRequired)

/** Receipt code not found. */
fun Messages.errorHomeReceiptNotFound(): String = text(MessageKeys.ErrorHomeReceiptNotFound)

/** Receipt code is a required argument. */
fun Messages.errorHomeReceiptRequired(): String = text(MessageKeys.ErrorHomeReceiptRequired)

/** The given value is not a number! */
fun Messages.errorNotANumber(): String = text(MessageKeys.ErrorNotANumber)

/** Choose a PNG or a JPEG image of at most 2 MB. */
fun Messages.errorProductImageInvalid(): String = text(MessageKeys.ErrorProductImageInvalid)

/** Enter the price as a number, such as 19.99. */
fun Messages.errorProductPriceMalformed(): String = text(MessageKeys.ErrorProductPriceMalformed)

/** Your session ended. Sign in again to continue. */
fun Messages.errorSigninSessionEnded(): String = text(MessageKeys.ErrorSigninSessionEnded)

/** Too many failed sign-ins. Try again later. */
fun Messages.errorSigninTooMany(): String = text(MessageKeys.ErrorSigninTooMany)

/** Too many failed sign-ins. Try again in {seconds,number} s. */
fun Messages.errorSigninTooManySeconds(seconds: Number): String = text(MessageKeys.ErrorSigninTooManySeconds, "seconds" to seconds)

/** Username or password not recognized! */
fun Messages.errorSigninUnrecognized(): String = text(MessageKeys.ErrorSigninUnrecognized)

/** An unexpected error occurred */
fun Messages.errorUnexpected(): String = text(MessageKeys.ErrorUnexpected)

/** An unexpected error occurred: {cause} */
fun Messages.errorUnexpectedWithCause(cause: Any?): String = text(MessageKeys.ErrorUnexpectedWithCause, "cause" to cause)

/** MM/dd/yyyy */
fun Messages.formatDate(): String = text(MessageKeys.FormatDate)

/** MM/dd/yyyy h:mm a */
fun Messages.formatDateTime(): String = text(MessageKeys.FormatDateTime)

/** Date unavailable */
fun Messages.formatDateUnavailable(): String = text(MessageKeys.FormatDateUnavailable)

/** . */
fun Messages.formatDecimalSeparator(): String = text(MessageKeys.FormatDecimalSeparator)

/** , */
fun Messages.formatGroupSeparator(): String = text(MessageKeys.FormatGroupSeparator)

/** Cart */
fun Messages.homeCart(): String = text(MessageKeys.HomeCart)

/** Hello, {name} */
fun Messages.homeGreeting(name: Any?): String = text(MessageKeys.HomeGreeting, "name" to name)

/** History */
fun Messages.homeHistory(): String = text(MessageKeys.HomeHistory)

/** Tap for details */
fun Messages.homeHistoryHint(): String = text(MessageKeys.HomeHistoryHint)

/** {count,number} item */
fun Messages.homeItemCountOne(count: Number): String = text(MessageKeys.HomeItemCountOne, "count" to count)

/** {count,number} items */
fun Messages.homeItemCountOther(count: Number): String = text(MessageKeys.HomeItemCountOther, "count" to count)

/** Loading products... */
fun Messages.homeLoadingProducts(): String = text(MessageKeys.HomeLoadingProducts)

/** Missing content for the home page */
fun Messages.homeMissingContent(): String = text(MessageKeys.HomeMissingContent)

/** No products available */
fun Messages.homeNoProducts(): String = text(MessageKeys.HomeNoProducts)

/** No purchases yet */
fun Messages.homeNoPurchases(): String = text(MessageKeys.HomeNoPurchases)

/** {page,number} / {pages,number} */
fun Messages.homePageOf(page: Number, pages: Number): String = text(MessageKeys.HomePageOf, "page" to page, "pages" to pages)

/** Products */
fun Messages.homeProducts(): String = text(MessageKeys.HomeProducts)

/** Sign out */
fun Messages.homeSignOut(): String = text(MessageKeys.HomeSignOut)

/** Sign out? Your cart will be emptied. */
fun Messages.homeSignOutQuestion(): String = text(MessageKeys.HomeSignOutQuestion)

/** Welcome, */
fun Messages.homeWelcome(): String = text(MessageKeys.HomeWelcome)

/** This page showcases rendering technologies that target the browser. These are experiments and proofs of concept exploring different approaches to the remote presentation layer of the Cube MVP framework. */
fun Messages.landingIntro(): String = text(MessageKeys.LandingIntro)

/** Error listing frontend contexts. */
fun Messages.landingListError(): String = text(MessageKeys.LandingListError)

/** No frontend context available. */
fun Messages.landingNoContexts(): String = text(MessageKeys.LandingNoContexts)

/** No description available. */
fun Messages.landingNoDescription(): String = text(MessageKeys.LandingNoDescription)

/** WeDoCode — Experimental Frontends */
fun Messages.landingTitle(): String = text(MessageKeys.LandingTitle)

/** Demo access: */
fun Messages.loginDemoAccess(): String = text(MessageKeys.LoginDemoAccess)

/** Fast delivery */
fun Messages.loginFeatureFastDelivery(): String = text(MessageKeys.LoginFeatureFastDelivery)

/** Hassle-free returns */
fun Messages.loginFeatureReturns(): String = text(MessageKeys.LoginFeatureReturns)

/** Secure checkout */
fun Messages.loginFeatureSecureCheckout(): String = text(MessageKeys.LoginFeatureSecureCheckout)

/** Password */
fun Messages.loginPassword(): String = text(MessageKeys.LoginPassword)

/** Enter your password */
fun Messages.loginPasswordPlaceholder(): String = text(MessageKeys.LoginPasswordPlaceholder)

/** Sign in */
fun Messages.loginSignIn(): String = text(MessageKeys.LoginSignIn)

/** Signing in... */
fun Messages.loginSigningIn(): String = text(MessageKeys.LoginSigningIn)

/** Sign in with your credentials to continue */
fun Messages.loginSubtitle(): String = text(MessageKeys.LoginSubtitle)

/** Username */
fun Messages.loginUsername(): String = text(MessageKeys.LoginUsername)

/** Enter your username */
fun Messages.loginUsernamePlaceholder(): String = text(MessageKeys.LoginUsernamePlaceholder)

/** Welcome */
fun Messages.loginWelcome(): String = text(MessageKeys.LoginWelcome)

/** Add to Cart */
fun Messages.productAddToCart(): String = text(MessageKeys.ProductAddToCart)

/** Back */
fun Messages.productBack(): String = text(MessageKeys.ProductBack)

/** Replace image */
fun Messages.productChangeImage(): String = text(MessageKeys.ProductChangeImage)

/** Change price */
fun Messages.productChangePrice(): String = text(MessageKeys.ProductChangePrice)

/** Change the price of {product} from {from} to {to}? */
fun Messages.productChangePriceQuestion(product: Any?, from: Any?, to: Any?): String = text(MessageKeys.ProductChangePriceQuestion, "product" to product, "from" to from, "to" to to)

/** The image of {product} was replaced. */
fun Messages.productImageChanged(product: Any?): String = text(MessageKeys.ProductImageChanged, "product" to product)

/** Checking the image... */
fun Messages.productImageChecking(): String = text(MessageKeys.ProductImageChecking)

/** Reading the image... */
fun Messages.productImageReading(): String = text(MessageKeys.ProductImageReading)

/** Saving the image... */
fun Messages.productImageSaving(): String = text(MessageKeys.ProductImageSaving)

/** Loading product... */
fun Messages.productLoading(): String = text(MessageKeys.ProductLoading)

/** New price */
fun Messages.productNewPrice(): String = text(MessageKeys.ProductNewPrice)

/** No description. */
fun Messages.productNoDescription(): String = text(MessageKeys.ProductNoDescription)

/** The price of {product} is now {price}. */
fun Messages.productPriceChanged(product: Any?, price: Any?): String = text(MessageKeys.ProductPriceChanged, "product" to product, "price" to price)

/** Decrease */
fun Messages.quantityDecrease(): String = text(MessageKeys.QuantityDecrease)

/** Increase */
fun Messages.quantityIncrease(): String = text(MessageKeys.QuantityIncrease)

/** Back to products */
fun Messages.receiptBackToProducts(): String = text(MessageKeys.ReceiptBackToProducts)

/** Purchase completed successfully! */
fun Messages.receiptCompleted(): String = text(MessageKeys.ReceiptCompleted)

/** Date: */
fun Messages.receiptDate(): String = text(MessageKeys.ReceiptDate)

/** Download receipt */
fun Messages.receiptDownload(): String = text(MessageKeys.ReceiptDownload)

/** Receipt of purchase {id,number} */
fun Messages.receiptFileTitle(id: Number): String = text(MessageKeys.ReceiptFileTitle, "id" to id)

/** ITEM */
fun Messages.receiptItem(): String = text(MessageKeys.ReceiptItem)

/** PRICE */
fun Messages.receiptPrice(): String = text(MessageKeys.ReceiptPrice)

/** QTY */
fun Messages.receiptQuantity(): String = text(MessageKeys.ReceiptQuantity)

/** {quantity,number}x */
fun Messages.receiptQuantityTimes(quantity: Number): String = text(MessageKeys.ReceiptQuantityTimes, "quantity" to quantity)

/** Purchase Receipt */
fun Messages.receiptTitle(): String = text(MessageKeys.ReceiptTitle)

/** TOTAL: */
fun Messages.receiptTotal(): String = text(MessageKeys.ReceiptTotal)

/**
 * The texts of this catalog: each language's in blocks of at most 256 keys, in key order, each loaded the
 * first time a key of it is asked.
 */
internal object CatalogTexts {

    /** The first word of the keys of this catalog: a module's namespace is none of them. */
    val NAMESPACES: Set<String> = setOf("alert", "apiError", "app", "cart", "connection", "dialog", "error", "format", "home", "landing", "login", "product", "quantity", "receipt")

    /** The text of [key] in [language] in this catalog; `null` when it has none. */
    fun text(language: Language, key: String): String? = when (language) {
        Language.EN_US -> EnUs.text(key)
        Language.PT_BR -> PtBr.text(key)
    }

    /** The first key of each block: a key is in the last block whose first key is not after it. */
    private val FIRST_KEYS: Array<String> = arrayOf("alert.ok")

    /** The block [key] would be in, by the first keys. */
    private fun blockOf(key: String): Int {
        var low = 0
        var high = FIRST_KEYS.size - 1
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (FIRST_KEYS[middle] <= key) low = middle else high = middle - 1
        }
        return low
    }

    /** The texts of en-US. */
    private object EnUs {
        fun text(key: String): String? = when (blockOf(key)) {
            0 -> EnUs0.TEXTS[key]
            else -> null
        }

        private object EnUs0 {
            val TEXTS: Map<String, String> = mapOf(
                "alert.ok" to "OK",
                "alert.title" to "Warning!",
                "apiError.api.forbidden" to "You may not do this.",
                "apiError.api.inProgress" to "This request is still being carried out. Try again in a moment.",
                "apiError.api.internal" to "Something went wrong on the server.",
                "apiError.api.invalidInput" to "The request has an invalid value.",
                "apiError.api.methodNotAllowed" to "The server does not take this request this way.",
                "apiError.api.notFound" to "The server does not know this request.",
                "apiError.api.sessionExpired" to "Your session ended. Sign in again to continue.",
                "apiError.api.tooManyRequests" to "Too many requests. Wait a moment and try again.",
                "apiError.api.unavailable" to "The service is unavailable now. Try again in a moment.",
                "apiError.product.invalidImage" to "The image must be a PNG or a JPEG of at most 2 MB.",
                "apiError.product.invalidPrice" to "The price must be more than zero, at most one million dollars, in whole cents.",
                "apiError.product.notFound" to "This product does not exist.",
                "apiError.purchase.invalidItem" to "A purchase has 1 to 1000 lines, each with a product and a quantity of at least 1.",
                "apiError.purchase.notFound" to "This purchase was not found.",
                "apiError.purchase.productNotFound" to "A product of the purchase does not exist.",
                "apiError.session.invalidCredentials" to "The user name or the password is wrong.",
                "app.byWedocode" to "By WeDoCode",
                "app.name" to "WDC Store",
                "app.store" to "Store",
                "app.tagline" to "Your trusted online store.",
                "cart.checkout" to "Checkout",
                "cart.continueShopping" to "Continue shopping",
                "cart.empty" to "Your cart is empty",
                "cart.emptyHint" to "Add products to get started",
                "cart.itemPriceTimesQuantity" to "{price} × {quantity,number}",
                "cart.quantity" to "Qty:",
                "cart.remove" to "Remove",
                "cart.removeQuestion" to "Remove {product} from the cart?",
                "cart.subtitle" to "Your selected products",
                "cart.title" to "Cart",
                "cart.total" to "Total:",
                "cart.viewProducts" to "View products",
                "connection.insecurePage" to "This page needs a secure connection (HTTPS) to work.",
                "connection.notConnected" to "Not connected.",
                "connection.outdatedApp" to "This app is out of date. Please update it to connect to the server.",
                "connection.outdatedPage" to "This page is out of date. Reload it to continue.",
                "connection.reconnectingInMinutes" to "Reconnecting in {minutes,number}m {seconds,number}s...",
                "connection.reconnectingInSeconds" to "Reconnecting in {seconds,number}s...",
                "connection.reconnectingNow" to "Reconnecting now...",
                "connection.replacedApp" to "This session was opened somewhere else. Restart the app to continue here.",
                "connection.replacedPage" to "This page was opened in another tab or window. Reload it to continue here.",
                "connection.retryNow" to "Retry now",
                "connection.uriNotReachable" to "The URI {uri} is not reachable",
                "dialog.alertTitleError" to "Something went wrong",
                "dialog.alertTitleInfo" to "Information",
                "dialog.alertTitleSuccess" to "Done",
                "dialog.alertTitleWarning" to "Attention",
                "dialog.close" to "OK",
                "dialog.confirmTitle" to "Please confirm",
                "dialog.no" to "No",
                "dialog.yes" to "Yes",
                "error.accessDenied" to "Access denied: {reason}",
                "error.cart.emptyPurchase" to "The cart must have at least one item to complete a purchase.",
                "error.cart.pricesChanged" to "The prices have changed. Check the new total and buy again to confirm.",
                "error.cart.productNotFound" to "Product not found in the database.",
                "error.cart.quantityAboveMaximum" to "A cart holds at most {max,number} of each product: the quantity was kept at that.",
                "error.cart.quantityAtLeastOne" to "The quantity of items in the cart must be at least 1 (one).",
                "error.cart.quantityBelowOne" to "Some products have a quantity of less than one item. Unable to purchase.",
                "error.cart.quantityMalformed" to "The quantity value is malformed.",
                "error.cart.unavailable" to "Cart unavailable. Please wait a moment and try again.",
                "error.connection" to "Could not reach the server. Check your connection.",
                "error.databaseOffline" to "The database is offline. Please wait a moment and try again.",
                "error.home.productNotFound" to "Product code not found.",
                "error.home.productRequired" to "Product code is a required argument.",
                "error.home.receiptNotFound" to "Receipt code not found.",
                "error.home.receiptRequired" to "Receipt code is a required argument.",
                "error.notANumber" to "The given value is not a number!",
                "error.product.imageInvalid" to "Choose a PNG or a JPEG image of at most 2 MB.",
                "error.product.priceMalformed" to "Enter the price as a number, such as 19.99.",
                "error.signin.sessionEnded" to "Your session ended. Sign in again to continue.",
                "error.signin.tooMany" to "Too many failed sign-ins. Try again later.",
                "error.signin.tooManySeconds" to "Too many failed sign-ins. Try again in {seconds,number} s.",
                "error.signin.unrecognized" to "Username or password not recognized!",
                "error.unexpected" to "An unexpected error occurred",
                "error.unexpectedWithCause" to "An unexpected error occurred: {cause}",
                "format.date" to "MM/dd/yyyy",
                "format.dateTime" to "MM/dd/yyyy h:mm a",
                "format.dateUnavailable" to "Date unavailable",
                "format.decimalSeparator" to ".",
                "format.groupSeparator" to ",",
                "home.cart" to "Cart",
                "home.greeting" to "Hello, {name}",
                "home.history" to "History",
                "home.historyHint" to "Tap for details",
                "home.itemCountOne" to "{count,number} item",
                "home.itemCountOther" to "{count,number} items",
                "home.loadingProducts" to "Loading products...",
                "home.missingContent" to "Missing content for the home page",
                "home.noProducts" to "No products available",
                "home.noPurchases" to "No purchases yet",
                "home.pageOf" to "{page,number} / {pages,number}",
                "home.products" to "Products",
                "home.signOut" to "Sign out",
                "home.signOutQuestion" to "Sign out? Your cart will be emptied.",
                "home.welcome" to "Welcome,",
                "landing.intro" to "This page showcases rendering technologies that target the browser. These are experiments and proofs of concept exploring different approaches to the remote presentation layer of the Cube MVP framework.",
                "landing.listError" to "Error listing frontend contexts.",
                "landing.noContexts" to "No frontend context available.",
                "landing.noDescription" to "No description available.",
                "landing.title" to "WeDoCode — Experimental Frontends",
                "login.demoAccess" to "Demo access:",
                "login.featureFastDelivery" to "Fast delivery",
                "login.featureReturns" to "Hassle-free returns",
                "login.featureSecureCheckout" to "Secure checkout",
                "login.password" to "Password",
                "login.passwordPlaceholder" to "Enter your password",
                "login.signIn" to "Sign in",
                "login.signingIn" to "Signing in...",
                "login.subtitle" to "Sign in with your credentials to continue",
                "login.username" to "Username",
                "login.usernamePlaceholder" to "Enter your username",
                "login.welcome" to "Welcome",
                "product.addToCart" to "Add to Cart",
                "product.back" to "Back",
                "product.changeImage" to "Replace image",
                "product.changePrice" to "Change price",
                "product.changePriceQuestion" to "Change the price of {product} from {from} to {to}?",
                "product.imageChanged" to "The image of {product} was replaced.",
                "product.imageChecking" to "Checking the image...",
                "product.imageReading" to "Reading the image...",
                "product.imageSaving" to "Saving the image...",
                "product.loading" to "Loading product...",
                "product.newPrice" to "New price",
                "product.noDescription" to "No description.",
                "product.priceChanged" to "The price of {product} is now {price}.",
                "quantity.decrease" to "Decrease",
                "quantity.increase" to "Increase",
                "receipt.backToProducts" to "Back to products",
                "receipt.completed" to "Purchase completed successfully!",
                "receipt.date" to "Date:",
                "receipt.download" to "Download receipt",
                "receipt.fileTitle" to "Receipt of purchase {id,number}",
                "receipt.item" to "ITEM",
                "receipt.price" to "PRICE",
                "receipt.quantity" to "QTY",
                "receipt.quantityTimes" to "{quantity,number}x",
                "receipt.title" to "Purchase Receipt",
                "receipt.total" to "TOTAL:",
            )
        }
    }

    /** The texts of pt-BR. */
    private object PtBr {
        fun text(key: String): String? = when (blockOf(key)) {
            0 -> PtBr0.TEXTS[key]
            else -> null
        }

        private object PtBr0 {
            val TEXTS: Map<String, String> = mapOf(
                "alert.ok" to "OK",
                "alert.title" to "Atenção!",
                "apiError.api.forbidden" to "Você não tem permissão para isso.",
                "apiError.api.inProgress" to "Esta requisição ainda está sendo executada. Tente de novo em um instante.",
                "apiError.api.internal" to "Algo deu errado no servidor.",
                "apiError.api.invalidInput" to "A requisição tem um valor inválido.",
                "apiError.api.methodNotAllowed" to "O servidor não atende esta requisição desta forma.",
                "apiError.api.notFound" to "O servidor não conhece esta requisição.",
                "apiError.api.sessionExpired" to "Sua sessão terminou. Entre de novo para continuar.",
                "apiError.api.tooManyRequests" to "Muitas requisições. Aguarde um instante e tente de novo.",
                "apiError.api.unavailable" to "O serviço está indisponível agora. Tente de novo em instantes.",
                "apiError.product.invalidImage" to "A imagem deve ser um PNG ou um JPEG de até 2 MB.",
                "apiError.product.invalidPrice" to "O preço deve ser maior que zero, no máximo um milhão de dólares, em centavos inteiros.",
                "apiError.product.notFound" to "Este produto não existe.",
                "apiError.purchase.invalidItem" to "Uma compra tem de 1 a 1000 linhas, cada uma com um produto e quantidade de pelo menos 1.",
                "apiError.purchase.notFound" to "Esta compra não foi encontrada.",
                "apiError.purchase.productNotFound" to "Um produto da compra não existe.",
                "apiError.session.invalidCredentials" to "O usuário ou a senha está errado.",
                "app.byWedocode" to "Por WeDoCode",
                "app.name" to "WDC Store",
                "app.store" to "Loja",
                "app.tagline" to "Sua loja online de confiança.",
                "cart.checkout" to "Finalizar compra",
                "cart.continueShopping" to "Continuar comprando",
                "cart.empty" to "Seu carrinho está vazio",
                "cart.emptyHint" to "Adicione produtos para começar",
                "cart.itemPriceTimesQuantity" to "{price} × {quantity,number}",
                "cart.quantity" to "Qtd.:",
                "cart.remove" to "Remover",
                "cart.removeQuestion" to "Remover {product} do carrinho?",
                "cart.subtitle" to "Os produtos que você escolheu",
                "cart.title" to "Carrinho",
                "cart.total" to "Total:",
                "cart.viewProducts" to "Ver produtos",
                "connection.insecurePage" to "Esta página precisa de uma conexão segura (HTTPS) para funcionar.",
                "connection.notConnected" to "Sem conexão.",
                "connection.outdatedApp" to "Este aplicativo está desatualizado. Atualize-o para se conectar ao servidor.",
                "connection.outdatedPage" to "Esta página está desatualizada. Recarregue-a para continuar.",
                "connection.reconnectingInMinutes" to "Reconectando em {minutes,number}min {seconds,number}s...",
                "connection.reconnectingInSeconds" to "Reconectando em {seconds,number}s...",
                "connection.reconnectingNow" to "Reconectando agora...",
                "connection.replacedApp" to "Esta sessão foi aberta em outro lugar. Reinicie o aplicativo para continuar aqui.",
                "connection.replacedPage" to "Esta página foi aberta em outra aba ou janela. Recarregue-a para continuar aqui.",
                "connection.retryNow" to "Tentar agora",
                "connection.uriNotReachable" to "O endereço {uri} não está acessível",
                "dialog.alertTitleError" to "Algo deu errado",
                "dialog.alertTitleInfo" to "Informação",
                "dialog.alertTitleSuccess" to "Pronto",
                "dialog.alertTitleWarning" to "Atenção",
                "dialog.close" to "OK",
                "dialog.confirmTitle" to "Confirme",
                "dialog.no" to "Não",
                "dialog.yes" to "Sim",
                "error.accessDenied" to "Acesso negado: {reason}",
                "error.cart.emptyPurchase" to "O carrinho precisa ter pelo menos um item para concluir a compra.",
                "error.cart.pricesChanged" to "Os preços mudaram. Confira o novo total e compre de novo para confirmar.",
                "error.cart.productNotFound" to "Produto não encontrado no banco de dados.",
                "error.cart.quantityAboveMaximum" to "Um carrinho leva no máximo {max,number} de cada produto: a quantidade ficou nesse valor.",
                "error.cart.quantityAtLeastOne" to "A quantidade de itens no carrinho deve ser de pelo menos 1 (um).",
                "error.cart.quantityBelowOne" to "Alguns produtos têm quantidade menor que um item. Não é possível comprar.",
                "error.cart.quantityMalformed" to "O valor da quantidade está mal formado.",
                "error.cart.unavailable" to "Carrinho indisponível. Aguarde um momento e tente de novo.",
                "error.connection" to "Não foi possível falar com o servidor. Verifique sua conexão.",
                "error.databaseOffline" to "O banco de dados está fora do ar. Aguarde um momento e tente de novo.",
                "error.home.productNotFound" to "Código de produto não encontrado.",
                "error.home.productRequired" to "O código do produto é obrigatório.",
                "error.home.receiptNotFound" to "Código de recibo não encontrado.",
                "error.home.receiptRequired" to "O código do recibo é obrigatório.",
                "error.notANumber" to "O valor informado não é um número!",
                "error.product.imageInvalid" to "Escolha uma imagem PNG ou JPEG de até 2 MB.",
                "error.product.priceMalformed" to "Informe o preço como número, por exemplo 19.99.",
                "error.signin.sessionEnded" to "Sua sessão terminou. Entre de novo para continuar.",
                "error.signin.tooMany" to "Muitas tentativas de entrada sem sucesso. Tente mais tarde.",
                "error.signin.tooManySeconds" to "Muitas tentativas de entrada sem sucesso. Tente de novo em {seconds,number} s.",
                "error.signin.unrecognized" to "Usuário ou senha não reconhecidos!",
                "error.unexpected" to "Ocorreu um erro inesperado",
                "error.unexpectedWithCause" to "Ocorreu um erro inesperado: {cause}",
                "format.date" to "dd/MM/yyyy",
                "format.dateTime" to "dd/MM/yyyy HH:mm",
                "format.dateUnavailable" to "Data indisponível",
                "format.decimalSeparator" to ",",
                "format.groupSeparator" to ".",
                "home.cart" to "Carrinho",
                "home.greeting" to "Olá, {name}",
                "home.history" to "Histórico",
                "home.historyHint" to "Toque para ver os detalhes",
                "home.itemCountOne" to "{count,number} item",
                "home.itemCountOther" to "{count,number} itens",
                "home.loadingProducts" to "Carregando produtos...",
                "home.missingContent" to "Falta o conteúdo da página inicial",
                "home.noProducts" to "Nenhum produto disponível",
                "home.noPurchases" to "Nenhuma compra ainda",
                "home.pageOf" to "{page,number} / {pages,number}",
                "home.products" to "Produtos",
                "home.signOut" to "Sair",
                "home.signOutQuestion" to "Sair? Seu carrinho será esvaziado.",
                "home.welcome" to "Olá,",
                "landing.intro" to "Esta página apresenta tecnologias de renderização voltadas ao navegador. São experimentos e provas de conceito que exploram abordagens diferentes para a camada de apresentação remota do framework Cube MVP.",
                "landing.listError" to "Erro ao listar os contextos de frontend.",
                "landing.noContexts" to "Nenhum contexto de frontend disponível.",
                "landing.noDescription" to "Sem descrição.",
                "landing.title" to "WeDoCode — Frontends experimentais",
                "login.demoAccess" to "Acesso de demonstração:",
                "login.featureFastDelivery" to "Entrega rápida",
                "login.featureReturns" to "Devolução sem complicação",
                "login.featureSecureCheckout" to "Pagamento seguro",
                "login.password" to "Senha",
                "login.passwordPlaceholder" to "Digite sua senha",
                "login.signIn" to "Entrar",
                "login.signingIn" to "Entrando...",
                "login.subtitle" to "Entre com suas credenciais para continuar",
                "login.username" to "Usuário",
                "login.usernamePlaceholder" to "Digite seu usuário",
                "login.welcome" to "Boas-vindas",
                "product.addToCart" to "Adicionar ao carrinho",
                "product.back" to "Voltar",
                "product.changeImage" to "Trocar imagem",
                "product.changePrice" to "Alterar preço",
                "product.changePriceQuestion" to "Mudar o preço de {product} de {from} para {to}?",
                "product.imageChanged" to "A imagem de {product} foi trocada.",
                "product.imageChecking" to "Conferindo a imagem...",
                "product.imageReading" to "Lendo a imagem...",
                "product.imageSaving" to "Salvando a imagem...",
                "product.loading" to "Carregando produto...",
                "product.newPrice" to "Novo preço",
                "product.noDescription" to "Sem descrição.",
                "product.priceChanged" to "O preço de {product} agora é {price}.",
                "quantity.decrease" to "Diminuir",
                "quantity.increase" to "Aumentar",
                "receipt.backToProducts" to "Voltar aos produtos",
                "receipt.completed" to "Compra concluída com sucesso!",
                "receipt.date" to "Data:",
                "receipt.download" to "Baixar recibo",
                "receipt.fileTitle" to "Recibo da compra {id,number}",
                "receipt.item" to "ITEM",
                "receipt.price" to "PREÇO",
                "receipt.quantity" to "QTD.",
                "receipt.quantityTimes" to "{quantity,number}x",
                "receipt.title" to "Recibo da compra",
                "receipt.total" to "TOTAL:",
            )
        }
    }
}

/** The CLDR plural category of a plain decimal in [language]: [i] its integer digits, [v] its fraction digits, [n] its absolute value. */
@Suppress("UNUSED_PARAMETER")
internal fun pluralCategoryOf(language: Language, i: Long, v: Int, n: Double): String = when (language) {
    Language.EN_US -> when {
        i == 1L && v == 0 -> "one"
        else -> "other"
    }
    Language.PT_BR -> when {
        i == 0L || i == 1L -> "one"
        i != 0L && i % 1000000L == 0L && v == 0 -> "many"
        else -> "other"
    }
}
