// Generated from br.com.wdc.kt.store.i18n/messages.<language>.json by ./gradlew :store-scripts:generateMessages: do not edit.
package br.com.wdc.store.presentation.i18n

import br.com.wdc.store.i18n.MessageKeys

/** You may not do this. */
fun Message.Companion.apiErrorApiForbidden(): Message = Message(MessageKeys.ApiErrorApiForbidden)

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

/** The service is unavailable now. Wait a moment and try again. */
fun Message.Companion.apiErrorApiUnavailable(): Message = Message(MessageKeys.ApiErrorApiUnavailable)

/** The price must be more than zero, at most one million dollars, in whole cents. */
fun Message.Companion.apiErrorProductInvalidPrice(): Message = Message(MessageKeys.ApiErrorProductInvalidPrice)

/** This product does not exist. */
fun Message.Companion.apiErrorProductNotFound(): Message = Message(MessageKeys.ApiErrorProductNotFound)

/** A line of the purchase has no product, or a quantity below one. */
fun Message.Companion.apiErrorPurchaseInvalidItem(): Message = Message(MessageKeys.ApiErrorPurchaseInvalidItem)

/** This purchase was not found. */
fun Message.Companion.apiErrorPurchaseNotFound(): Message = Message(MessageKeys.ApiErrorPurchaseNotFound)

/** A product of the purchase does not exist. */
fun Message.Companion.apiErrorPurchaseProductNotFound(): Message = Message(MessageKeys.ApiErrorPurchaseProductNotFound)

/** The user name or the password is wrong. */
fun Message.Companion.apiErrorSessionInvalidCredentials(): Message = Message(MessageKeys.ApiErrorSessionInvalidCredentials)

/** Connecting in {minutes}m {seconds}s... */
fun Message.Companion.browserConnectingInMinutes(minutes: Any, seconds: Any): Message = Message(MessageKeys.BrowserConnectingInMinutes, mapOf("minutes" to minutes.toString(), "seconds" to seconds.toString()))

/** Connecting in {seconds}s... */
fun Message.Companion.browserConnectingInSeconds(seconds: Any): Message = Message(MessageKeys.BrowserConnectingInSeconds, mapOf("seconds" to seconds.toString()))

/** Connecting now... */
fun Message.Companion.browserConnectingNow(): Message = Message(MessageKeys.BrowserConnectingNow)

/** This page needs a secure connection (HTTPS) to work. */
fun Message.Companion.browserInsecure(): Message = Message(MessageKeys.BrowserInsecure)

/** Missing content for the home page */
fun Message.Companion.browserMissingHomeContent(): Message = Message(MessageKeys.BrowserMissingHomeContent)

/** Not connected. */
fun Message.Companion.browserNotConnected(): Message = Message(MessageKeys.BrowserNotConnected)

/** This page is out of date. Reload it to continue. */
fun Message.Companion.browserOutdated(): Message = Message(MessageKeys.BrowserOutdated)

/** This page was opened in another tab or window. Reload it to continue here. */
fun Message.Companion.browserTakenOver(): Message = Message(MessageKeys.BrowserTakenOver)

/** Try now */
fun Message.Companion.browserTryNow(): Message = Message(MessageKeys.BrowserTryNow)

/** An unexpected error occurred */
fun Message.Companion.browserUnexpectedError(): Message = Message(MessageKeys.BrowserUnexpectedError)

/** The URI {uri} is not reachable */
fun Message.Companion.browserUriNotReachable(uri: Any): Message = Message(MessageKeys.BrowserUriNotReachable, mapOf("uri" to uri.toString()))

/** Warning! */
fun Message.Companion.browserWarning(): Message = Message(MessageKeys.BrowserWarning)

/** Buy */
fun Message.Companion.cartBuy(): Message = Message(MessageKeys.CartBuy)

/** Your cart is empty */
fun Message.Companion.cartEmpty(): Message = Message(MessageKeys.CartEmpty)

/** Add products to start shopping */
fun Message.Companion.cartEmptyHint(): Message = Message(MessageKeys.CartEmptyHint)

/** {price} × {quantity} */
fun Message.Companion.cartItemPriceTimesQuantity(price: Any, quantity: Any): Message = Message(MessageKeys.CartItemPriceTimesQuantity, mapOf("price" to price.toString(), "quantity" to quantity.toString()))

/** Remove */
fun Message.Companion.cartRemove(): Message = Message(MessageKeys.CartRemove)

/** Remove {product} from the cart? */
fun Message.Companion.cartRemoveQuestion(product: Any): Message = Message(MessageKeys.CartRemoveQuestion, mapOf("product" to product.toString()))

/** Shopping Cart */
fun Message.Companion.cartTitle(): Message = Message(MessageKeys.CartTitle)

/** WDC Store */
fun Message.Companion.commonAppName(): Message = Message(MessageKeys.CommonAppName)

/** Continue Shopping */
fun Message.Companion.commonContinueShopping(): Message = Message(MessageKeys.CommonContinueShopping)

/** Date unavailable */
fun Message.Companion.commonDateUnavailable(): Message = Message(MessageKeys.CommonDateUnavailable)

/** Decrease */
fun Message.Companion.commonDecrease(): Message = Message(MessageKeys.CommonDecrease)

/** Increase */
fun Message.Companion.commonIncrease(): Message = Message(MessageKeys.CommonIncrease)

/** {count} item */
fun Message.Companion.commonItemCountOne(count: Any): Message = Message(MessageKeys.CommonItemCountOne, mapOf("count" to count.toString()))

/** {count} items */
fun Message.Companion.commonItemCountOther(count: Any): Message = Message(MessageKeys.CommonItemCountOther, mapOf("count" to count.toString()))

/** OK */
fun Message.Companion.commonOk(): Message = Message(MessageKeys.CommonOk)

/** Total: */
fun Message.Companion.commonTotal(): Message = Message(MessageKeys.CommonTotal)

/** Something went wrong */
fun Message.Companion.dialogAlertTitleError(): Message = Message(MessageKeys.DialogAlertTitleError)

/** Notice */
fun Message.Companion.dialogAlertTitleInfo(): Message = Message(MessageKeys.DialogAlertTitleInfo)

/** Done */
fun Message.Companion.dialogAlertTitleSuccess(): Message = Message(MessageKeys.DialogAlertTitleSuccess)

/** Attention */
fun Message.Companion.dialogAlertTitleWarning(): Message = Message(MessageKeys.DialogAlertTitleWarning)

/** Confirm */
fun Message.Companion.dialogConfirmTitle(): Message = Message(MessageKeys.DialogConfirmTitle)

/** No */
fun Message.Companion.dialogNo(): Message = Message(MessageKeys.DialogNo)

/** Yes */
fun Message.Companion.dialogYes(): Message = Message(MessageKeys.DialogYes)

/** The cart is not available. Please wait a moment and try again. */
fun Message.Companion.errorCartNotAvailable(): Message = Message(MessageKeys.ErrorCartNotAvailable)

/** The prices have changed. Check the new total and buy again to confirm. */
fun Message.Companion.errorCartPricesChanged(): Message = Message(MessageKeys.ErrorCartPricesChanged)

/** Failed to communicate with the server. Check your connection. */
fun Message.Companion.errorConnectionFailed(): Message = Message(MessageKeys.ErrorConnectionFailed)

/** The database is offline! */
fun Message.Companion.errorDatabaseOffline(): Message = Message(MessageKeys.ErrorDatabaseOffline)

/** The database is currently offline. Please wait a moment and try again. */
fun Message.Companion.errorDatabaseOfflineRetry(): Message = Message(MessageKeys.ErrorDatabaseOfflineRetry)

/** There must be at least one item in the cart to complete a purchase. */
fun Message.Companion.errorEmptyCartPurchase(): Message = Message(MessageKeys.ErrorEmptyCartPurchase)

/** Invalid quantity format. */
fun Message.Companion.errorInvalidQuantityFormat(): Message = Message(MessageKeys.ErrorInvalidQuantityFormat)

/** Some products have a quantity of less than one item. Unable to purchase. */
fun Message.Companion.errorItemQuantityBelowOne(): Message = Message(MessageKeys.ErrorItemQuantityBelowOne)

/** Malformed product code. */
fun Message.Companion.errorMalformedProductCode(): Message = Message(MessageKeys.ErrorMalformedProductCode)

/** Malformed quantity value. */
fun Message.Companion.errorMalformedQuantity(): Message = Message(MessageKeys.ErrorMalformedQuantity)

/** Product code not found. */
fun Message.Companion.errorProductCodeNotFound(): Message = Message(MessageKeys.ErrorProductCodeNotFound)

/** Product code is a required argument. */
fun Message.Companion.errorProductCodeRequired(): Message = Message(MessageKeys.ErrorProductCodeRequired)

/** Product not found in the database. */
fun Message.Companion.errorProductNotInDatabase(): Message = Message(MessageKeys.ErrorProductNotInDatabase)

/** Enter the price as a number, such as 19.99. */
fun Message.Companion.errorProductPriceMalformed(): Message = Message(MessageKeys.ErrorProductPriceMalformed)

/** The quantity was limited to {maximum}, the most a cart holds of one product. */
fun Message.Companion.errorQuantityAboveMaximum(maximum: Any): Message = Message(MessageKeys.ErrorQuantityAboveMaximum, mapOf("maximum" to maximum.toString()))

/** The quantity of items in the cart must be at least 1 (one). */
fun Message.Companion.errorQuantityAtLeastOne(): Message = Message(MessageKeys.ErrorQuantityAtLeastOne)

/** Receipt code not found. */
fun Message.Companion.errorReceiptCodeNotFound(): Message = Message(MessageKeys.ErrorReceiptCodeNotFound)

/** Receipt code is a required argument. */
fun Message.Companion.errorReceiptCodeRequired(): Message = Message(MessageKeys.ErrorReceiptCodeRequired)

/** Your session has expired. Please sign in again. */
fun Message.Companion.errorSessionExpired(): Message = Message(MessageKeys.ErrorSessionExpired)

/** Too many failed sign-ins. Try again in a few minutes. */
fun Message.Companion.errorTooManySignIns(): Message = Message(MessageKeys.ErrorTooManySignIns)

/** Too many failed sign-ins. Try again in {seconds} seconds. */
fun Message.Companion.errorTooManySignInsSeconds(seconds: Any): Message = Message(MessageKeys.ErrorTooManySignInsSeconds, mapOf("seconds" to seconds.toString()))

/** Unexpected error */
fun Message.Companion.errorUnexpected(): Message = Message(MessageKeys.ErrorUnexpected)

/** Unexpected error: {cause} */
fun Message.Companion.errorUnexpectedWithCause(cause: Any): Message = Message(MessageKeys.ErrorUnexpectedWithCause, mapOf("cause" to cause.toString()))

/** Username or password not recognized! */
fun Message.Companion.errorUserOrPasswordNotRecognized(): Message = Message(MessageKeys.ErrorUserOrPasswordNotRecognized)

/** {month}/{day}/{year} */
fun Message.Companion.formatDate(month: Any, day: Any, year: Any): Message = Message(MessageKeys.FormatDate, mapOf("month" to month.toString(), "day" to day.toString(), "year" to year.toString()))

/** Cart */
fun Message.Companion.homeCart(): Message = Message(MessageKeys.HomeCart)

/** Hello, {name} */
fun Message.Companion.homeGreeting(name: Any): Message = Message(MessageKeys.HomeGreeting, mapOf("name" to name.toString()))

/** Sign out */
fun Message.Companion.homeSignOut(): Message = Message(MessageKeys.HomeSignOut)

/** Sign out? The cart will be emptied. */
fun Message.Companion.homeSignOutQuestion(): Message = Message(MessageKeys.HomeSignOutQuestion)

/** Products */
fun Message.Companion.homeTabProducts(): Message = Message(MessageKeys.HomeTabProducts)

/** Purchases */
fun Message.Companion.homeTabPurchases(): Message = Message(MessageKeys.HomeTabPurchases)

/** Password */
fun Message.Companion.loginPassword(): Message = Message(MessageKeys.LoginPassword)

/** Sign in */
fun Message.Companion.loginSignIn(): Message = Message(MessageKeys.LoginSignIn)

/** Sign in to continue */
fun Message.Companion.loginSubtitle(): Message = Message(MessageKeys.LoginSubtitle)

/** Username */
fun Message.Companion.loginUsername(): Message = Message(MessageKeys.LoginUsername)

/** Add to Cart */
fun Message.Companion.productAddToCart(): Message = Message(MessageKeys.ProductAddToCart)

/** Back */
fun Message.Companion.productBack(): Message = Message(MessageKeys.ProductBack)

/** Change Price */
fun Message.Companion.productChangePrice(): Message = Message(MessageKeys.ProductChangePrice)

/** Change the price of {product} from {oldPrice} to {newPrice}? */
fun Message.Companion.productChangePriceQuestion(product: Any, oldPrice: Any, newPrice: Any): Message = Message(MessageKeys.ProductChangePriceQuestion, mapOf("product" to product.toString(), "oldPrice" to oldPrice.toString(), "newPrice" to newPrice.toString()))

/** Loading product... */
fun Message.Companion.productLoading(): Message = Message(MessageKeys.ProductLoading)

/** New price: */
fun Message.Companion.productNewPrice(): Message = Message(MessageKeys.ProductNewPrice)

/** {product} now costs {price}. */
fun Message.Companion.productPriceChanged(product: Any, price: Any): Message = Message(MessageKeys.ProductPriceChanged, mapOf("product" to product.toString(), "price" to price.toString()))

/** Qty: */
fun Message.Companion.productQuantity(): Message = Message(MessageKeys.ProductQuantity)

/** No products available */
fun Message.Companion.productsEmpty(): Message = Message(MessageKeys.ProductsEmpty)

/** Loading products... */
fun Message.Companion.productsLoading(): Message = Message(MessageKeys.ProductsLoading)

/** Products */
fun Message.Companion.productsTitle(): Message = Message(MessageKeys.ProductsTitle)

/** No purchases yet */
fun Message.Companion.purchasesEmpty(): Message = Message(MessageKeys.PurchasesEmpty)

/** {page} / {pages} */
fun Message.Companion.purchasesPageOf(page: Any, pages: Any): Message = Message(MessageKeys.PurchasesPageOf, mapOf("page" to page.toString(), "pages" to pages.toString()))

/** Purchases */
fun Message.Companion.purchasesTitle(): Message = Message(MessageKeys.PurchasesTitle)

/** Amount */
fun Message.Companion.receiptColumnAmount(): Message = Message(MessageKeys.ReceiptColumnAmount)

/** Item */
fun Message.Companion.receiptColumnItem(): Message = Message(MessageKeys.ReceiptColumnItem)

/** Qty */
fun Message.Companion.receiptColumnQty(): Message = Message(MessageKeys.ReceiptColumnQty)

/** Purchase completed successfully! */
fun Message.Companion.receiptPurchaseCompleted(): Message = Message(MessageKeys.ReceiptPurchaseCompleted)

/** {quantity}x */
fun Message.Companion.receiptQuantityTimes(quantity: Any): Message = Message(MessageKeys.ReceiptQuantityTimes, mapOf("quantity" to quantity.toString()))

/** Receipt */
fun Message.Companion.receiptTitle(): Message = Message(MessageKeys.ReceiptTitle)
