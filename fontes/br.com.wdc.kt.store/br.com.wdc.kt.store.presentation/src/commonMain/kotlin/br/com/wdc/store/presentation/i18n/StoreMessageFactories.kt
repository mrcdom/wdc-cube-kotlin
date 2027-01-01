// Generated from br.com.wdc.kt.store.i18n/catalog/<language>/*.json by ./gradlew :store-scripts:generateMessages: do not edit.
package br.com.wdc.store.presentation.i18n

import br.com.wdc.store.i18n.MessageArgs
import br.com.wdc.store.i18n.MessageKeys

/** OK */
fun Message.Companion.alertOk(): Message = Message(MessageKeys.AlertOk)

/** Warning! */
fun Message.Companion.alertTitle(): Message = Message(MessageKeys.AlertTitle)

/** You may not do this. */
fun Message.Companion.apiErrorApiForbidden(): Message = Message(MessageKeys.ApiErrorApiForbidden)

/** This request is still being carried out. Try again in a moment. */
fun Message.Companion.apiErrorApiInProgress(): Message = Message(MessageKeys.ApiErrorApiInProgress)

/** Something went wrong on the server. */
fun Message.Companion.apiErrorApiInternal(): Message = Message(MessageKeys.ApiErrorApiInternal)

/** The request has an invalid value. */
fun Message.Companion.apiErrorApiInvalidInput(): Message = Message(MessageKeys.ApiErrorApiInvalidInput)

/** The server does not take this request this way. */
fun Message.Companion.apiErrorApiMethodNotAllowed(): Message = Message(MessageKeys.ApiErrorApiMethodNotAllowed)

/** The server does not know this request. */
fun Message.Companion.apiErrorApiNotFound(): Message = Message(MessageKeys.ApiErrorApiNotFound)

/** Your session ended. Sign in again to continue. */
fun Message.Companion.apiErrorApiSessionExpired(): Message = Message(MessageKeys.ApiErrorApiSessionExpired)

/** Too many requests. Wait a moment and try again. */
fun Message.Companion.apiErrorApiTooManyRequests(): Message = Message(MessageKeys.ApiErrorApiTooManyRequests)

/** The service is unavailable now. Try again in a moment. */
fun Message.Companion.apiErrorApiUnavailable(): Message = Message(MessageKeys.ApiErrorApiUnavailable)

/** The image must be a PNG or a JPEG of at most 2 MB. */
fun Message.Companion.apiErrorProductInvalidImage(): Message = Message(MessageKeys.ApiErrorProductInvalidImage)

/** The price must be more than zero, at most one million dollars, in whole cents. */
fun Message.Companion.apiErrorProductInvalidPrice(): Message = Message(MessageKeys.ApiErrorProductInvalidPrice)

/** This product does not exist. */
fun Message.Companion.apiErrorProductNotFound(): Message = Message(MessageKeys.ApiErrorProductNotFound)

/** A purchase has 1 to 1000 lines, each with a product and a quantity of at least 1. */
fun Message.Companion.apiErrorPurchaseInvalidItem(): Message = Message(MessageKeys.ApiErrorPurchaseInvalidItem)

/** This purchase was not found. */
fun Message.Companion.apiErrorPurchaseNotFound(): Message = Message(MessageKeys.ApiErrorPurchaseNotFound)

/** A product of the purchase does not exist. */
fun Message.Companion.apiErrorPurchaseProductNotFound(): Message = Message(MessageKeys.ApiErrorPurchaseProductNotFound)

/** The user name or the password is wrong. */
fun Message.Companion.apiErrorSessionInvalidCredentials(): Message = Message(MessageKeys.ApiErrorSessionInvalidCredentials)

/** By WeDoCode */
fun Message.Companion.appByWedocode(): Message = Message(MessageKeys.AppByWedocode)

/** WDC Store */
fun Message.Companion.appName(): Message = Message(MessageKeys.AppName)

/** Store */
fun Message.Companion.appStore(): Message = Message(MessageKeys.AppStore)

/** Your trusted online store. */
fun Message.Companion.appTagline(): Message = Message(MessageKeys.AppTagline)

/** Checkout */
fun Message.Companion.cartCheckout(): Message = Message(MessageKeys.CartCheckout)

/** Continue shopping */
fun Message.Companion.cartContinueShopping(): Message = Message(MessageKeys.CartContinueShopping)

/** Your cart is empty */
fun Message.Companion.cartEmpty(): Message = Message(MessageKeys.CartEmpty)

/** Add products to get started */
fun Message.Companion.cartEmptyHint(): Message = Message(MessageKeys.CartEmptyHint)

/** {price} × {quantity,number} */
fun Message.Companion.cartItemPriceTimesQuantity(price: Any, quantity: Number): Message = Message(MessageKeys.CartItemPriceTimesQuantity, mapOf("price" to (price as? Message ?: price.toString()), "quantity" to MessageArgs.number(quantity)))

/** Qty: */
fun Message.Companion.cartQuantity(): Message = Message(MessageKeys.CartQuantity)

/** Remove */
fun Message.Companion.cartRemove(): Message = Message(MessageKeys.CartRemove)

/** Remove {product} from the cart? */
fun Message.Companion.cartRemoveQuestion(product: Any): Message = Message(MessageKeys.CartRemoveQuestion, mapOf("product" to (product as? Message ?: product.toString())))

/** Your selected products */
fun Message.Companion.cartSubtitle(): Message = Message(MessageKeys.CartSubtitle)

/** Cart */
fun Message.Companion.cartTitle(): Message = Message(MessageKeys.CartTitle)

/** Total: */
fun Message.Companion.cartTotal(): Message = Message(MessageKeys.CartTotal)

/** View products */
fun Message.Companion.cartViewProducts(): Message = Message(MessageKeys.CartViewProducts)

/** This page needs a secure connection (HTTPS) to work. */
fun Message.Companion.connectionInsecurePage(): Message = Message(MessageKeys.ConnectionInsecurePage)

/** Not connected. */
fun Message.Companion.connectionNotConnected(): Message = Message(MessageKeys.ConnectionNotConnected)

/** This app is out of date. Please update it to connect to the server. */
fun Message.Companion.connectionOutdatedApp(): Message = Message(MessageKeys.ConnectionOutdatedApp)

/** This page is out of date. Reload it to continue. */
fun Message.Companion.connectionOutdatedPage(): Message = Message(MessageKeys.ConnectionOutdatedPage)

/** Reconnecting in {minutes,number}m {seconds,number}s... */
fun Message.Companion.connectionReconnectingInMinutes(minutes: Number, seconds: Number): Message = Message(MessageKeys.ConnectionReconnectingInMinutes, mapOf("minutes" to MessageArgs.number(minutes), "seconds" to MessageArgs.number(seconds)))

/** Reconnecting in {seconds,number}s... */
fun Message.Companion.connectionReconnectingInSeconds(seconds: Number): Message = Message(MessageKeys.ConnectionReconnectingInSeconds, mapOf("seconds" to MessageArgs.number(seconds)))

/** Reconnecting now... */
fun Message.Companion.connectionReconnectingNow(): Message = Message(MessageKeys.ConnectionReconnectingNow)

/** This session was opened somewhere else. Restart the app to continue here. */
fun Message.Companion.connectionReplacedApp(): Message = Message(MessageKeys.ConnectionReplacedApp)

/** This page was opened in another tab or window. Reload it to continue here. */
fun Message.Companion.connectionReplacedPage(): Message = Message(MessageKeys.ConnectionReplacedPage)

/** Retry now */
fun Message.Companion.connectionRetryNow(): Message = Message(MessageKeys.ConnectionRetryNow)

/** The URI {uri} is not reachable */
fun Message.Companion.connectionUriNotReachable(uri: Any): Message = Message(MessageKeys.ConnectionUriNotReachable, mapOf("uri" to (uri as? Message ?: uri.toString())))

/** Something went wrong */
fun Message.Companion.dialogAlertTitleError(): Message = Message(MessageKeys.DialogAlertTitleError)

/** Information */
fun Message.Companion.dialogAlertTitleInfo(): Message = Message(MessageKeys.DialogAlertTitleInfo)

/** Done */
fun Message.Companion.dialogAlertTitleSuccess(): Message = Message(MessageKeys.DialogAlertTitleSuccess)

/** Attention */
fun Message.Companion.dialogAlertTitleWarning(): Message = Message(MessageKeys.DialogAlertTitleWarning)

/** OK */
fun Message.Companion.dialogClose(): Message = Message(MessageKeys.DialogClose)

/** Please confirm */
fun Message.Companion.dialogConfirmTitle(): Message = Message(MessageKeys.DialogConfirmTitle)

/** No */
fun Message.Companion.dialogNo(): Message = Message(MessageKeys.DialogNo)

/** Yes */
fun Message.Companion.dialogYes(): Message = Message(MessageKeys.DialogYes)

/** Access denied: {reason} */
fun Message.Companion.errorAccessDenied(reason: Any): Message = Message(MessageKeys.ErrorAccessDenied, mapOf("reason" to (reason as? Message ?: reason.toString())))

/** The cart must have at least one item to complete a purchase. */
fun Message.Companion.errorCartEmptyPurchase(): Message = Message(MessageKeys.ErrorCartEmptyPurchase)

/** The prices have changed. Check the new total and buy again to confirm. */
fun Message.Companion.errorCartPricesChanged(): Message = Message(MessageKeys.ErrorCartPricesChanged)

/** Product not found in the database. */
fun Message.Companion.errorCartProductNotFound(): Message = Message(MessageKeys.ErrorCartProductNotFound)

/** A cart holds at most {max,number} of each product: the quantity was kept at that. */
fun Message.Companion.errorCartQuantityAboveMaximum(max: Number): Message = Message(MessageKeys.ErrorCartQuantityAboveMaximum, mapOf("max" to MessageArgs.number(max)))

/** The quantity of items in the cart must be at least 1 (one). */
fun Message.Companion.errorCartQuantityAtLeastOne(): Message = Message(MessageKeys.ErrorCartQuantityAtLeastOne)

/** Some products have a quantity of less than one item. Unable to purchase. */
fun Message.Companion.errorCartQuantityBelowOne(): Message = Message(MessageKeys.ErrorCartQuantityBelowOne)

/** The quantity value is malformed. */
fun Message.Companion.errorCartQuantityMalformed(): Message = Message(MessageKeys.ErrorCartQuantityMalformed)

/** Cart unavailable. Please wait a moment and try again. */
fun Message.Companion.errorCartUnavailable(): Message = Message(MessageKeys.ErrorCartUnavailable)

/** Could not reach the server. Check your connection. */
fun Message.Companion.errorConnection(): Message = Message(MessageKeys.ErrorConnection)

/** The database is offline. Please wait a moment and try again. */
fun Message.Companion.errorDatabaseOffline(): Message = Message(MessageKeys.ErrorDatabaseOffline)

/** Product code not found. */
fun Message.Companion.errorHomeProductNotFound(): Message = Message(MessageKeys.ErrorHomeProductNotFound)

/** Product code is a required argument. */
fun Message.Companion.errorHomeProductRequired(): Message = Message(MessageKeys.ErrorHomeProductRequired)

/** Receipt code not found. */
fun Message.Companion.errorHomeReceiptNotFound(): Message = Message(MessageKeys.ErrorHomeReceiptNotFound)

/** Receipt code is a required argument. */
fun Message.Companion.errorHomeReceiptRequired(): Message = Message(MessageKeys.ErrorHomeReceiptRequired)

/** The given value is not a number! */
fun Message.Companion.errorNotANumber(): Message = Message(MessageKeys.ErrorNotANumber)

/** Choose a PNG or a JPEG image of at most 2 MB. */
fun Message.Companion.errorProductImageInvalid(): Message = Message(MessageKeys.ErrorProductImageInvalid)

/** Enter the price as a number, such as 19.99. */
fun Message.Companion.errorProductPriceMalformed(): Message = Message(MessageKeys.ErrorProductPriceMalformed)

/** Your session ended. Sign in again to continue. */
fun Message.Companion.errorSigninSessionEnded(): Message = Message(MessageKeys.ErrorSigninSessionEnded)

/** Too many failed sign-ins. Try again later. */
fun Message.Companion.errorSigninTooMany(): Message = Message(MessageKeys.ErrorSigninTooMany)

/** Too many failed sign-ins. Try again in {seconds,number} s. */
fun Message.Companion.errorSigninTooManySeconds(seconds: Number): Message = Message(MessageKeys.ErrorSigninTooManySeconds, mapOf("seconds" to MessageArgs.number(seconds)))

/** Username or password not recognized! */
fun Message.Companion.errorSigninUnrecognized(): Message = Message(MessageKeys.ErrorSigninUnrecognized)

/** An unexpected error occurred */
fun Message.Companion.errorUnexpected(): Message = Message(MessageKeys.ErrorUnexpected)

/** An unexpected error occurred: {cause} */
fun Message.Companion.errorUnexpectedWithCause(cause: Any): Message = Message(MessageKeys.ErrorUnexpectedWithCause, mapOf("cause" to (cause as? Message ?: cause.toString())))

/** MM/dd/yyyy */
fun Message.Companion.formatDate(): Message = Message(MessageKeys.FormatDate)

/** MM/dd/yyyy h:mm a */
fun Message.Companion.formatDateTime(): Message = Message(MessageKeys.FormatDateTime)

/** Date unavailable */
fun Message.Companion.formatDateUnavailable(): Message = Message(MessageKeys.FormatDateUnavailable)

/** . */
fun Message.Companion.formatDecimalSeparator(): Message = Message(MessageKeys.FormatDecimalSeparator)

/** , */
fun Message.Companion.formatGroupSeparator(): Message = Message(MessageKeys.FormatGroupSeparator)

/** Cart */
fun Message.Companion.homeCart(): Message = Message(MessageKeys.HomeCart)

/** Hello, {name} */
fun Message.Companion.homeGreeting(name: Any): Message = Message(MessageKeys.HomeGreeting, mapOf("name" to (name as? Message ?: name.toString())))

/** History */
fun Message.Companion.homeHistory(): Message = Message(MessageKeys.HomeHistory)

/** Tap for details */
fun Message.Companion.homeHistoryHint(): Message = Message(MessageKeys.HomeHistoryHint)

/** {count,number} item */
fun Message.Companion.homeItemCountOne(count: Number): Message = Message(MessageKeys.HomeItemCountOne, mapOf("count" to MessageArgs.number(count)))

/** {count,number} items */
fun Message.Companion.homeItemCountOther(count: Number): Message = Message(MessageKeys.HomeItemCountOther, mapOf("count" to MessageArgs.number(count)))

/** Loading products... */
fun Message.Companion.homeLoadingProducts(): Message = Message(MessageKeys.HomeLoadingProducts)

/** Missing content for the home page */
fun Message.Companion.homeMissingContent(): Message = Message(MessageKeys.HomeMissingContent)

/** No products available */
fun Message.Companion.homeNoProducts(): Message = Message(MessageKeys.HomeNoProducts)

/** No purchases yet */
fun Message.Companion.homeNoPurchases(): Message = Message(MessageKeys.HomeNoPurchases)

/** {page,number} / {pages,number} */
fun Message.Companion.homePageOf(page: Number, pages: Number): Message = Message(MessageKeys.HomePageOf, mapOf("page" to MessageArgs.number(page), "pages" to MessageArgs.number(pages)))

/** Products */
fun Message.Companion.homeProducts(): Message = Message(MessageKeys.HomeProducts)

/** Sign out */
fun Message.Companion.homeSignOut(): Message = Message(MessageKeys.HomeSignOut)

/** Sign out? Your cart will be emptied. */
fun Message.Companion.homeSignOutQuestion(): Message = Message(MessageKeys.HomeSignOutQuestion)

/** Welcome, */
fun Message.Companion.homeWelcome(): Message = Message(MessageKeys.HomeWelcome)

/** This page showcases rendering technologies that target the browser. These are experiments and proofs of concept exploring different approaches to the remote presentation layer of the Cube MVP framework. */
fun Message.Companion.landingIntro(): Message = Message(MessageKeys.LandingIntro)

/** Error listing frontend contexts. */
fun Message.Companion.landingListError(): Message = Message(MessageKeys.LandingListError)

/** No frontend context available. */
fun Message.Companion.landingNoContexts(): Message = Message(MessageKeys.LandingNoContexts)

/** No description available. */
fun Message.Companion.landingNoDescription(): Message = Message(MessageKeys.LandingNoDescription)

/** WeDoCode — Experimental Frontends */
fun Message.Companion.landingTitle(): Message = Message(MessageKeys.LandingTitle)

/** Demo access: */
fun Message.Companion.loginDemoAccess(): Message = Message(MessageKeys.LoginDemoAccess)

/** Fast delivery */
fun Message.Companion.loginFeatureFastDelivery(): Message = Message(MessageKeys.LoginFeatureFastDelivery)

/** Hassle-free returns */
fun Message.Companion.loginFeatureReturns(): Message = Message(MessageKeys.LoginFeatureReturns)

/** Secure checkout */
fun Message.Companion.loginFeatureSecureCheckout(): Message = Message(MessageKeys.LoginFeatureSecureCheckout)

/** Password */
fun Message.Companion.loginPassword(): Message = Message(MessageKeys.LoginPassword)

/** Enter your password */
fun Message.Companion.loginPasswordPlaceholder(): Message = Message(MessageKeys.LoginPasswordPlaceholder)

/** Sign in */
fun Message.Companion.loginSignIn(): Message = Message(MessageKeys.LoginSignIn)

/** Signing in... */
fun Message.Companion.loginSigningIn(): Message = Message(MessageKeys.LoginSigningIn)

/** Sign in with your credentials to continue */
fun Message.Companion.loginSubtitle(): Message = Message(MessageKeys.LoginSubtitle)

/** Username */
fun Message.Companion.loginUsername(): Message = Message(MessageKeys.LoginUsername)

/** Enter your username */
fun Message.Companion.loginUsernamePlaceholder(): Message = Message(MessageKeys.LoginUsernamePlaceholder)

/** Welcome */
fun Message.Companion.loginWelcome(): Message = Message(MessageKeys.LoginWelcome)

/** Add to Cart */
fun Message.Companion.productAddToCart(): Message = Message(MessageKeys.ProductAddToCart)

/** Back */
fun Message.Companion.productBack(): Message = Message(MessageKeys.ProductBack)

/** Replace image */
fun Message.Companion.productChangeImage(): Message = Message(MessageKeys.ProductChangeImage)

/** Change price */
fun Message.Companion.productChangePrice(): Message = Message(MessageKeys.ProductChangePrice)

/** Change the price of {product} from {from} to {to}? */
fun Message.Companion.productChangePriceQuestion(product: Any, from: Any, to: Any): Message = Message(MessageKeys.ProductChangePriceQuestion, mapOf("product" to (product as? Message ?: product.toString()), "from" to (from as? Message ?: from.toString()), "to" to (to as? Message ?: to.toString())))

/** The image of {product} was replaced. */
fun Message.Companion.productImageChanged(product: Any): Message = Message(MessageKeys.ProductImageChanged, mapOf("product" to (product as? Message ?: product.toString())))

/** Checking the image... */
fun Message.Companion.productImageChecking(): Message = Message(MessageKeys.ProductImageChecking)

/** Reading the image... */
fun Message.Companion.productImageReading(): Message = Message(MessageKeys.ProductImageReading)

/** Saving the image... */
fun Message.Companion.productImageSaving(): Message = Message(MessageKeys.ProductImageSaving)

/** Loading product... */
fun Message.Companion.productLoading(): Message = Message(MessageKeys.ProductLoading)

/** New price */
fun Message.Companion.productNewPrice(): Message = Message(MessageKeys.ProductNewPrice)

/** No description. */
fun Message.Companion.productNoDescription(): Message = Message(MessageKeys.ProductNoDescription)

/** The price of {product} is now {price}. */
fun Message.Companion.productPriceChanged(product: Any, price: Any): Message = Message(MessageKeys.ProductPriceChanged, mapOf("product" to (product as? Message ?: product.toString()), "price" to (price as? Message ?: price.toString())))

/** Decrease */
fun Message.Companion.quantityDecrease(): Message = Message(MessageKeys.QuantityDecrease)

/** Increase */
fun Message.Companion.quantityIncrease(): Message = Message(MessageKeys.QuantityIncrease)

/** Back to products */
fun Message.Companion.receiptBackToProducts(): Message = Message(MessageKeys.ReceiptBackToProducts)

/** Purchase completed successfully! */
fun Message.Companion.receiptCompleted(): Message = Message(MessageKeys.ReceiptCompleted)

/** Date: */
fun Message.Companion.receiptDate(): Message = Message(MessageKeys.ReceiptDate)

/** Download receipt */
fun Message.Companion.receiptDownload(): Message = Message(MessageKeys.ReceiptDownload)

/** Receipt of purchase {id,number} */
fun Message.Companion.receiptFileTitle(id: Number): Message = Message(MessageKeys.ReceiptFileTitle, mapOf("id" to MessageArgs.number(id)))

/** ITEM */
fun Message.Companion.receiptItem(): Message = Message(MessageKeys.ReceiptItem)

/** PRICE */
fun Message.Companion.receiptPrice(): Message = Message(MessageKeys.ReceiptPrice)

/** QTY */
fun Message.Companion.receiptQuantity(): Message = Message(MessageKeys.ReceiptQuantity)

/** {quantity,number}x */
fun Message.Companion.receiptQuantityTimes(quantity: Number): Message = Message(MessageKeys.ReceiptQuantityTimes, mapOf("quantity" to MessageArgs.number(quantity)))

/** Purchase Receipt */
fun Message.Companion.receiptTitle(): Message = Message(MessageKeys.ReceiptTitle)

/** TOTAL: */
fun Message.Companion.receiptTotal(): Message = Message(MessageKeys.ReceiptTotal)
