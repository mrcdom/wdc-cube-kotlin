// Generated from br.com.wdc.kt.store.i18n/catalog/<language>/*.json by ./gradlew :store-scripts:generateMessages: do not edit.

/** The languages of the catalogs, the default first, each by its tag (`Language.PT_BR`). */
export const Language = {
  EN_US: 'en-US',
  PT_BR: 'pt-BR',
} as const
export type Language = (typeof Language)[keyof typeof Language]

/** The languages of the catalogs; the first is the default. */
export const LANGUAGES: readonly Language[] = Object.values(Language)
export const DEFAULT_LANGUAGE: Language = Language.EN_US

export type MessageKey =
  | 'alert.ok'
  | 'alert.title'
  | 'apiError.api.forbidden'
  | 'apiError.api.inProgress'
  | 'apiError.api.internal'
  | 'apiError.api.invalidInput'
  | 'apiError.api.methodNotAllowed'
  | 'apiError.api.notFound'
  | 'apiError.api.sessionExpired'
  | 'apiError.api.tooManyRequests'
  | 'apiError.api.unavailable'
  | 'apiError.product.invalidImage'
  | 'apiError.product.invalidPrice'
  | 'apiError.product.notFound'
  | 'apiError.purchase.invalidItem'
  | 'apiError.purchase.notFound'
  | 'apiError.purchase.productNotFound'
  | 'apiError.session.invalidCredentials'
  | 'app.byWedocode'
  | 'app.name'
  | 'app.store'
  | 'app.tagline'
  | 'cart.checkout'
  | 'cart.continueShopping'
  | 'cart.empty'
  | 'cart.emptyHint'
  | 'cart.itemPriceTimesQuantity'
  | 'cart.quantity'
  | 'cart.remove'
  | 'cart.removeQuestion'
  | 'cart.subtitle'
  | 'cart.title'
  | 'cart.total'
  | 'cart.viewProducts'
  | 'connection.insecurePage'
  | 'connection.notConnected'
  | 'connection.outdatedApp'
  | 'connection.outdatedPage'
  | 'connection.reconnectingInMinutes'
  | 'connection.reconnectingInSeconds'
  | 'connection.reconnectingNow'
  | 'connection.replacedApp'
  | 'connection.replacedPage'
  | 'connection.retryNow'
  | 'connection.uriNotReachable'
  | 'dialog.alertTitleError'
  | 'dialog.alertTitleInfo'
  | 'dialog.alertTitleSuccess'
  | 'dialog.alertTitleWarning'
  | 'dialog.close'
  | 'dialog.confirmTitle'
  | 'dialog.no'
  | 'dialog.yes'
  | 'error.accessDenied'
  | 'error.cart.emptyPurchase'
  | 'error.cart.pricesChanged'
  | 'error.cart.productNotFound'
  | 'error.cart.quantityAboveMaximum'
  | 'error.cart.quantityAtLeastOne'
  | 'error.cart.quantityBelowOne'
  | 'error.cart.quantityMalformed'
  | 'error.cart.unavailable'
  | 'error.connection'
  | 'error.databaseOffline'
  | 'error.home.productNotFound'
  | 'error.home.productRequired'
  | 'error.home.receiptNotFound'
  | 'error.home.receiptRequired'
  | 'error.notANumber'
  | 'error.product.imageInvalid'
  | 'error.product.priceMalformed'
  | 'error.signin.sessionEnded'
  | 'error.signin.tooMany'
  | 'error.signin.tooManySeconds'
  | 'error.signin.unrecognized'
  | 'error.unexpected'
  | 'error.unexpectedWithCause'
  | 'format.date'
  | 'format.dateTime'
  | 'format.dateUnavailable'
  | 'format.decimalSeparator'
  | 'format.groupSeparator'
  | 'home.cart'
  | 'home.greeting'
  | 'home.history'
  | 'home.historyHint'
  | 'home.itemCountOne'
  | 'home.itemCountOther'
  | 'home.loadingProducts'
  | 'home.missingContent'
  | 'home.noProducts'
  | 'home.noPurchases'
  | 'home.pageOf'
  | 'home.products'
  | 'home.signOut'
  | 'home.signOutQuestion'
  | 'home.welcome'
  | 'login.demoAccess'
  | 'login.featureFastDelivery'
  | 'login.featureReturns'
  | 'login.featureSecureCheckout'
  | 'login.password'
  | 'login.passwordPlaceholder'
  | 'login.signIn'
  | 'login.signingIn'
  | 'login.subtitle'
  | 'login.username'
  | 'login.usernamePlaceholder'
  | 'login.welcome'
  | 'product.addToCart'
  | 'product.back'
  | 'product.changeImage'
  | 'product.changePrice'
  | 'product.changePriceQuestion'
  | 'product.imageChanged'
  | 'product.imageChecking'
  | 'product.imageReading'
  | 'product.imageSaving'
  | 'product.loading'
  | 'product.newPrice'
  | 'product.noDescription'
  | 'product.priceChanged'
  | 'quantity.decrease'
  | 'quantity.increase'
  | 'receipt.backToProducts'
  | 'receipt.completed'
  | 'receipt.date'
  | 'receipt.download'
  | 'receipt.fileTitle'
  | 'receipt.item'
  | 'receipt.price'
  | 'receipt.quantity'
  | 'receipt.quantityTimes'
  | 'receipt.title'
  | 'receipt.total'

const CATALOGS: Record<Language, Record<MessageKey, string>> = {
  'en-US': {
    'alert.ok': 'OK',
    'alert.title': 'Warning!',
    'apiError.api.forbidden': 'You may not do this.',
    'apiError.api.inProgress': 'This request is still being carried out. Try again in a moment.',
    'apiError.api.internal': 'Something went wrong on the server.',
    'apiError.api.invalidInput': 'The request has an invalid value.',
    'apiError.api.methodNotAllowed': 'The server does not take this request this way.',
    'apiError.api.notFound': 'The server does not know this request.',
    'apiError.api.sessionExpired': 'Your session ended. Sign in again to continue.',
    'apiError.api.tooManyRequests': 'Too many requests. Wait a moment and try again.',
    'apiError.api.unavailable': 'The service is unavailable now. Try again in a moment.',
    'apiError.product.invalidImage': 'The image must be a PNG or a JPEG of at most 2 MB.',
    'apiError.product.invalidPrice': 'The price must be more than zero, at most one million dollars, in whole cents.',
    'apiError.product.notFound': 'This product does not exist.',
    'apiError.purchase.invalidItem': 'A purchase has 1 to 1000 lines, each with a product and a quantity of at least 1.',
    'apiError.purchase.notFound': 'This purchase was not found.',
    'apiError.purchase.productNotFound': 'A product of the purchase does not exist.',
    'apiError.session.invalidCredentials': 'The user name or the password is wrong.',
    'app.byWedocode': 'By WeDoCode',
    'app.name': 'WDC Store',
    'app.store': 'Store',
    'app.tagline': 'Your trusted online store.',
    'cart.checkout': 'Checkout',
    'cart.continueShopping': 'Continue shopping',
    'cart.empty': 'Your cart is empty',
    'cart.emptyHint': 'Add products to get started',
    'cart.itemPriceTimesQuantity': '{price} × {quantity,number}',
    'cart.quantity': 'Qty:',
    'cart.remove': 'Remove',
    'cart.removeQuestion': 'Remove {product} from the cart?',
    'cart.subtitle': 'Your selected products',
    'cart.title': 'Cart',
    'cart.total': 'Total:',
    'cart.viewProducts': 'View products',
    'connection.insecurePage': 'This page needs a secure connection (HTTPS) to work.',
    'connection.notConnected': 'Not connected.',
    'connection.outdatedApp': 'This app is out of date. Please update it to connect to the server.',
    'connection.outdatedPage': 'This page is out of date. Reload it to continue.',
    'connection.reconnectingInMinutes': 'Reconnecting in {minutes,number}m {seconds,number}s...',
    'connection.reconnectingInSeconds': 'Reconnecting in {seconds,number}s...',
    'connection.reconnectingNow': 'Reconnecting now...',
    'connection.replacedApp': 'This session was opened somewhere else. Restart the app to continue here.',
    'connection.replacedPage': 'This page was opened in another tab or window. Reload it to continue here.',
    'connection.retryNow': 'Retry now',
    'connection.uriNotReachable': 'The URI {uri} is not reachable',
    'dialog.alertTitleError': 'Something went wrong',
    'dialog.alertTitleInfo': 'Information',
    'dialog.alertTitleSuccess': 'Done',
    'dialog.alertTitleWarning': 'Attention',
    'dialog.close': 'OK',
    'dialog.confirmTitle': 'Please confirm',
    'dialog.no': 'No',
    'dialog.yes': 'Yes',
    'error.accessDenied': 'Access denied: {reason}',
    'error.cart.emptyPurchase': 'The cart must have at least one item to complete a purchase.',
    'error.cart.pricesChanged': 'The prices have changed. Check the new total and buy again to confirm.',
    'error.cart.productNotFound': 'Product not found in the database.',
    'error.cart.quantityAboveMaximum': 'A cart holds at most {max,number} of each product: the quantity was kept at that.',
    'error.cart.quantityAtLeastOne': 'The quantity of items in the cart must be at least 1 (one).',
    'error.cart.quantityBelowOne': 'Some products have a quantity of less than one item. Unable to purchase.',
    'error.cart.quantityMalformed': 'The quantity value is malformed.',
    'error.cart.unavailable': 'Cart unavailable. Please wait a moment and try again.',
    'error.connection': 'Could not reach the server. Check your connection.',
    'error.databaseOffline': 'The database is offline. Please wait a moment and try again.',
    'error.home.productNotFound': 'Product code not found.',
    'error.home.productRequired': 'Product code is a required argument.',
    'error.home.receiptNotFound': 'Receipt code not found.',
    'error.home.receiptRequired': 'Receipt code is a required argument.',
    'error.notANumber': 'The given value is not a number!',
    'error.product.imageInvalid': 'Choose a PNG or a JPEG image of at most 2 MB.',
    'error.product.priceMalformed': 'Enter the price as a number, such as 19.99.',
    'error.signin.sessionEnded': 'Your session ended. Sign in again to continue.',
    'error.signin.tooMany': 'Too many failed sign-ins. Try again later.',
    'error.signin.tooManySeconds': 'Too many failed sign-ins. Try again in {seconds,number} s.',
    'error.signin.unrecognized': 'Username or password not recognized!',
    'error.unexpected': 'An unexpected error occurred',
    'error.unexpectedWithCause': 'An unexpected error occurred: {cause}',
    'format.date': 'MM/dd/yyyy',
    'format.dateTime': 'MM/dd/yyyy h:mm a',
    'format.dateUnavailable': 'Date unavailable',
    'format.decimalSeparator': '.',
    'format.groupSeparator': ',',
    'home.cart': 'Cart',
    'home.greeting': 'Hello, {name}',
    'home.history': 'History',
    'home.historyHint': 'Tap for details',
    'home.itemCountOne': '{count,number} item',
    'home.itemCountOther': '{count,number} items',
    'home.loadingProducts': 'Loading products...',
    'home.missingContent': 'Missing content for the home page',
    'home.noProducts': 'No products available',
    'home.noPurchases': 'No purchases yet',
    'home.pageOf': '{page,number} / {pages,number}',
    'home.products': 'Products',
    'home.signOut': 'Sign out',
    'home.signOutQuestion': 'Sign out? Your cart will be emptied.',
    'home.welcome': 'Welcome,',
    'login.demoAccess': 'Demo access:',
    'login.featureFastDelivery': 'Fast delivery',
    'login.featureReturns': 'Hassle-free returns',
    'login.featureSecureCheckout': 'Secure checkout',
    'login.password': 'Password',
    'login.passwordPlaceholder': 'Enter your password',
    'login.signIn': 'Sign in',
    'login.signingIn': 'Signing in...',
    'login.subtitle': 'Sign in with your credentials to continue',
    'login.username': 'Username',
    'login.usernamePlaceholder': 'Enter your username',
    'login.welcome': 'Welcome',
    'product.addToCart': 'Add to Cart',
    'product.back': 'Back',
    'product.changeImage': 'Replace image',
    'product.changePrice': 'Change price',
    'product.changePriceQuestion': 'Change the price of {product} from {from} to {to}?',
    'product.imageChanged': 'The image of {product} was replaced.',
    'product.imageChecking': 'Checking the image...',
    'product.imageReading': 'Reading the image...',
    'product.imageSaving': 'Saving the image...',
    'product.loading': 'Loading product...',
    'product.newPrice': 'New price',
    'product.noDescription': 'No description.',
    'product.priceChanged': 'The price of {product} is now {price}.',
    'quantity.decrease': 'Decrease',
    'quantity.increase': 'Increase',
    'receipt.backToProducts': 'Back to products',
    'receipt.completed': 'Purchase completed successfully!',
    'receipt.date': 'Date:',
    'receipt.download': 'Download receipt',
    'receipt.fileTitle': 'Receipt of purchase {id,number}',
    'receipt.item': 'ITEM',
    'receipt.price': 'PRICE',
    'receipt.quantity': 'QTY',
    'receipt.quantityTimes': '{quantity,number}x',
    'receipt.title': 'Purchase Receipt',
    'receipt.total': 'TOTAL:',
  },
  'pt-BR': {
    'alert.ok': 'OK',
    'alert.title': 'Atenção!',
    'apiError.api.forbidden': 'Você não tem permissão para isso.',
    'apiError.api.inProgress': 'Esta requisição ainda está sendo executada. Tente de novo em um instante.',
    'apiError.api.internal': 'Algo deu errado no servidor.',
    'apiError.api.invalidInput': 'A requisição tem um valor inválido.',
    'apiError.api.methodNotAllowed': 'O servidor não atende esta requisição desta forma.',
    'apiError.api.notFound': 'O servidor não conhece esta requisição.',
    'apiError.api.sessionExpired': 'Sua sessão terminou. Entre de novo para continuar.',
    'apiError.api.tooManyRequests': 'Muitas requisições. Aguarde um instante e tente de novo.',
    'apiError.api.unavailable': 'O serviço está indisponível agora. Tente de novo em instantes.',
    'apiError.product.invalidImage': 'A imagem deve ser um PNG ou um JPEG de até 2 MB.',
    'apiError.product.invalidPrice': 'O preço deve ser maior que zero, no máximo um milhão de dólares, em centavos inteiros.',
    'apiError.product.notFound': 'Este produto não existe.',
    'apiError.purchase.invalidItem': 'Uma compra tem de 1 a 1000 linhas, cada uma com um produto e quantidade de pelo menos 1.',
    'apiError.purchase.notFound': 'Esta compra não foi encontrada.',
    'apiError.purchase.productNotFound': 'Um produto da compra não existe.',
    'apiError.session.invalidCredentials': 'O usuário ou a senha está errado.',
    'app.byWedocode': 'Por WeDoCode',
    'app.name': 'WDC Store',
    'app.store': 'Loja',
    'app.tagline': 'Sua loja online de confiança.',
    'cart.checkout': 'Finalizar compra',
    'cart.continueShopping': 'Continuar comprando',
    'cart.empty': 'Seu carrinho está vazio',
    'cart.emptyHint': 'Adicione produtos para começar',
    'cart.itemPriceTimesQuantity': '{price} × {quantity,number}',
    'cart.quantity': 'Qtd.:',
    'cart.remove': 'Remover',
    'cart.removeQuestion': 'Remover {product} do carrinho?',
    'cart.subtitle': 'Os produtos que você escolheu',
    'cart.title': 'Carrinho',
    'cart.total': 'Total:',
    'cart.viewProducts': 'Ver produtos',
    'connection.insecurePage': 'Esta página precisa de uma conexão segura (HTTPS) para funcionar.',
    'connection.notConnected': 'Sem conexão.',
    'connection.outdatedApp': 'Este aplicativo está desatualizado. Atualize-o para se conectar ao servidor.',
    'connection.outdatedPage': 'Esta página está desatualizada. Recarregue-a para continuar.',
    'connection.reconnectingInMinutes': 'Reconectando em {minutes,number}min {seconds,number}s...',
    'connection.reconnectingInSeconds': 'Reconectando em {seconds,number}s...',
    'connection.reconnectingNow': 'Reconectando agora...',
    'connection.replacedApp': 'Esta sessão foi aberta em outro lugar. Reinicie o aplicativo para continuar aqui.',
    'connection.replacedPage': 'Esta página foi aberta em outra aba ou janela. Recarregue-a para continuar aqui.',
    'connection.retryNow': 'Tentar agora',
    'connection.uriNotReachable': 'O endereço {uri} não está acessível',
    'dialog.alertTitleError': 'Algo deu errado',
    'dialog.alertTitleInfo': 'Informação',
    'dialog.alertTitleSuccess': 'Pronto',
    'dialog.alertTitleWarning': 'Atenção',
    'dialog.close': 'OK',
    'dialog.confirmTitle': 'Confirme',
    'dialog.no': 'Não',
    'dialog.yes': 'Sim',
    'error.accessDenied': 'Acesso negado: {reason}',
    'error.cart.emptyPurchase': 'O carrinho precisa ter pelo menos um item para concluir a compra.',
    'error.cart.pricesChanged': 'Os preços mudaram. Confira o novo total e compre de novo para confirmar.',
    'error.cart.productNotFound': 'Produto não encontrado no banco de dados.',
    'error.cart.quantityAboveMaximum': 'Um carrinho leva no máximo {max,number} de cada produto: a quantidade ficou nesse valor.',
    'error.cart.quantityAtLeastOne': 'A quantidade de itens no carrinho deve ser de pelo menos 1 (um).',
    'error.cart.quantityBelowOne': 'Alguns produtos têm quantidade menor que um item. Não é possível comprar.',
    'error.cart.quantityMalformed': 'O valor da quantidade está mal formado.',
    'error.cart.unavailable': 'Carrinho indisponível. Aguarde um momento e tente de novo.',
    'error.connection': 'Não foi possível falar com o servidor. Verifique sua conexão.',
    'error.databaseOffline': 'O banco de dados está fora do ar. Aguarde um momento e tente de novo.',
    'error.home.productNotFound': 'Código de produto não encontrado.',
    'error.home.productRequired': 'O código do produto é obrigatório.',
    'error.home.receiptNotFound': 'Código de recibo não encontrado.',
    'error.home.receiptRequired': 'O código do recibo é obrigatório.',
    'error.notANumber': 'O valor informado não é um número!',
    'error.product.imageInvalid': 'Escolha uma imagem PNG ou JPEG de até 2 MB.',
    'error.product.priceMalformed': 'Informe o preço como número, por exemplo 19.99.',
    'error.signin.sessionEnded': 'Sua sessão terminou. Entre de novo para continuar.',
    'error.signin.tooMany': 'Muitas tentativas de entrada sem sucesso. Tente mais tarde.',
    'error.signin.tooManySeconds': 'Muitas tentativas de entrada sem sucesso. Tente de novo em {seconds,number} s.',
    'error.signin.unrecognized': 'Usuário ou senha não reconhecidos!',
    'error.unexpected': 'Ocorreu um erro inesperado',
    'error.unexpectedWithCause': 'Ocorreu um erro inesperado: {cause}',
    'format.date': 'dd/MM/yyyy',
    'format.dateTime': 'dd/MM/yyyy HH:mm',
    'format.dateUnavailable': 'Data indisponível',
    'format.decimalSeparator': ',',
    'format.groupSeparator': '.',
    'home.cart': 'Carrinho',
    'home.greeting': 'Olá, {name}',
    'home.history': 'Histórico',
    'home.historyHint': 'Toque para ver os detalhes',
    'home.itemCountOne': '{count,number} item',
    'home.itemCountOther': '{count,number} itens',
    'home.loadingProducts': 'Carregando produtos...',
    'home.missingContent': 'Falta o conteúdo da página inicial',
    'home.noProducts': 'Nenhum produto disponível',
    'home.noPurchases': 'Nenhuma compra ainda',
    'home.pageOf': '{page,number} / {pages,number}',
    'home.products': 'Produtos',
    'home.signOut': 'Sair',
    'home.signOutQuestion': 'Sair? Seu carrinho será esvaziado.',
    'home.welcome': 'Olá,',
    'login.demoAccess': 'Acesso de demonstração:',
    'login.featureFastDelivery': 'Entrega rápida',
    'login.featureReturns': 'Devolução sem complicação',
    'login.featureSecureCheckout': 'Pagamento seguro',
    'login.password': 'Senha',
    'login.passwordPlaceholder': 'Digite sua senha',
    'login.signIn': 'Entrar',
    'login.signingIn': 'Entrando...',
    'login.subtitle': 'Entre com suas credenciais para continuar',
    'login.username': 'Usuário',
    'login.usernamePlaceholder': 'Digite seu usuário',
    'login.welcome': 'Boas-vindas',
    'product.addToCart': 'Adicionar ao carrinho',
    'product.back': 'Voltar',
    'product.changeImage': 'Trocar imagem',
    'product.changePrice': 'Alterar preço',
    'product.changePriceQuestion': 'Mudar o preço de {product} de {from} para {to}?',
    'product.imageChanged': 'A imagem de {product} foi trocada.',
    'product.imageChecking': 'Conferindo a imagem...',
    'product.imageReading': 'Lendo a imagem...',
    'product.imageSaving': 'Salvando a imagem...',
    'product.loading': 'Carregando produto...',
    'product.newPrice': 'Novo preço',
    'product.noDescription': 'Sem descrição.',
    'product.priceChanged': 'O preço de {product} agora é {price}.',
    'quantity.decrease': 'Diminuir',
    'quantity.increase': 'Aumentar',
    'receipt.backToProducts': 'Voltar aos produtos',
    'receipt.completed': 'Compra concluída com sucesso!',
    'receipt.date': 'Data:',
    'receipt.download': 'Baixar recibo',
    'receipt.fileTitle': 'Recibo da compra {id,number}',
    'receipt.item': 'ITEM',
    'receipt.price': 'PREÇO',
    'receipt.quantity': 'QTD.',
    'receipt.quantityTimes': '{quantity,number}x',
    'receipt.title': 'Recibo da compra',
    'receipt.total': 'TOTAL:',
  },
}

/** The language of a browser's tag (`pt-BR`, `pt`): the same tag, else the same language, else the default. */
export function languageOf(tag: string | null | undefined): Language {
  if (!tag) return DEFAULT_LANGUAGE
  const wanted = tag.replace(/_/g, '-').toLowerCase()
  return (
    LANGUAGES.find((it) => it.toLowerCase() === wanted) ??
    LANGUAGES.find((it) => it.split('-')[0].toLowerCase() === wanted.split('-')[0]) ??
    DEFAULT_LANGUAGE
  )
}

/** A text to show, as it travels from the presentation: a key of the catalog and the values of its placeholders. */
export interface CatalogMessage {
  key: string
  args?: Record<string, MessageArg>
}

/** The value of a placeholder: a number, a date and a date-time travel as text; a message as a message. */
export type MessageArg = string | number | CatalogMessage | null | undefined

/**
 * The UI texts in one language: each key's text, each placeholder replaced by its argument, formatted by the type it
 * declares: `{name}` as it is, `{name,number}` a plain decimal with the language's separators, `{name,date}` an ISO
 * date with `format.date`, `{name,datetime}` an ISO instant with `format.dateTime` in the browser's time zone,
 * `{name,message}` a message of its own in the same language. `{n, plural, =0 {…} one {…} other {…}}` shows the
 * branch of the exact match, else of the number's plural category in the language (`Intl.PluralRules`), else
 * `other`, its `#` the number; `{x, select, a {…} other {…}}` the branch of the value, else `other`. A value that
 * does not read as its type shows as it is; a placeholder without an argument stays as it is; an argument given as
 * `null` shows as nothing.
 */
export class Messages {
  // a field and an assignment, not a parameter property: Node runs this file by stripping its types
  readonly language: Language

  constructor(language: Language) {
    this.language = language
  }

  private raw(key: string): string {
    return (CATALOGS[this.language] as Record<string, string>)[key] ?? (CATALOGS[DEFAULT_LANGUAGE] as Record<string, string>)[key] ?? key
  }

  text(key: MessageKey | string, args: Record<string, MessageArg> = {}): string {
    return this.render(this.raw(key), args, undefined)
  }

  /** The text of a presenter's message, its nested messages alike; empty for none. */
  translate(message: CatalogMessage | null | undefined): string {
    return message && typeof message.key === 'string' && message.key ? this.text(message.key, message.args ?? {}) : ''
  }

  /** A civil date with this language's `format.date`. */
  date(year: number, month: number, day: number): string {
    return this.pattern(this.raw('format.date'), year, month, day, 0, 0, 0)
  }

  /** A plain decimal (`-1234.5`) with this language's separators (`-1,234.5`, `-1.234,5`); anything else as it is. */
  numberText(value: string): string {
    const match = /^(-?)(\d+)(?:\.(\d+))?$/.exec(value)
    if (!match) return value
    const whole = match[2].replace(/\B(?=(\d{3})+$)/g, this.raw('format.groupSeparator'))
    const fraction = match[3] === undefined ? '' : this.raw('format.decimalSeparator') + match[3]
    return match[1] + whole + fraction
  }

  /** An ISO date (`2026-12-18`) with this language's `format.date`; anything else as it is. */
  dateText(value: string): string {
    const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value)
    if (!match) return value
    const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])]
    const date = new Date(2000, month - 1, day)
    date.setFullYear(year)
    if (date.getFullYear() !== year || date.getMonth() !== month - 1 || date.getDate() !== day) return value
    return this.pattern(this.raw('format.date'), year, month, day, 0, 0, 0)
  }

  /** An ISO instant (`2026-12-18T13:40:00Z`, or with an offset) with this language's `format.dateTime`, in the browser's time zone; anything else as it is. */
  dateTimeText(value: string): string {
    if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:\d{2})$/.test(value)) return value
    const date = new Date(value)
    if (isNaN(date.getTime())) return value
    return this.pattern(this.raw('format.dateTime'), date.getFullYear(), date.getMonth() + 1, date.getDate(), date.getHours(), date.getMinutes(), date.getSeconds())
  }

  /** The CLDR plural category (`one`, `many`, `other`…) of a plain decimal in this language; `other` for anything else. */
  pluralCategory(value: string): string {
    if (!/^-?\d+(?:\.\d+)?$/.test(value)) return 'other'
    const rules = (PLURAL_RULES[this.language] ??= new Intl.PluralRules(this.language))
    return rules.select(Math.abs(Number(value)))
  }

  /** `text` with the placeholders replaced; `#` is the number of the plural it is in, when it is in one. */
  private render(text: string, args: Record<string, MessageArg>, pound: string | undefined): string {
    let out = ''
    let i = 0
    while (i < text.length) {
      const c = text[i]
      if (c === '#' && pound !== undefined) {
        out += pound
        i++
        continue
      }
      const close = c === '{' ? closing(text, i) : -1
      if (close > i) {
        out += this.placeholder(text.substring(i + 1, close), args, pound) ?? text.substring(i, close + 1)
        i = close + 1
        continue
      }
      out += c
      i++
    }
    return out
  }

  /** A placeholder's text, from what is inside its braces; `undefined` when it has no argument. */
  private placeholder(inner: string, args: Record<string, MessageArg>, pound: string | undefined): string | undefined {
    const comma = inner.indexOf(',')
    const name = (comma < 0 ? inner : inner.substring(0, comma)).trim()
    if (!(name in args)) return undefined
    const value = args[name]
    if (comma < 0) return this.argument(undefined, value)
    const rest = inner.substring(comma + 1)
    const second = rest.indexOf(',')
    const type = (second < 0 ? rest : rest.substring(0, second)).trim()
    if (second < 0 || (type !== 'plural' && type !== 'select')) return this.argument(type, value)
    const branches = branchesOf(rest.substring(second + 1))
    const plain = value === null || value === undefined ? '' : typeof value === 'number' ? plainNumber(value) : String(value)
    if (type === 'select') return this.render(branches[plain] ?? branches['other'] ?? '', args, pound)
    const branch = branches['=' + trimZeros(plain)] ?? branches[this.pluralCategory(plain)] ?? branches['other']
    return this.render(branch ?? '', args, this.numberText(plain))
  }

  private argument(type: string | undefined, value: MessageArg): string {
    if (value === null || value === undefined) return ''
    if (typeof value === 'object') return this.translate(value)
    const plain = typeof value === 'number' ? plainNumber(value) : String(value)
    switch (type) {
      case 'number':
        return this.numberText(plain)
      case 'date':
        return this.dateText(plain)
      case 'datetime':
        return this.dateTimeText(plain)
      default:
        return plain
    }
  }

  /** `yyyy`/`yy` year, `MM`/`M` month, `dd`/`d` day, `HH`/`H` hour, `hh`/`h` 12-hour clock, `mm`/`m` minute, `ss`/`s` second, `a` AM/PM. */
  private pattern(format: string, year: number, month: number, day: number, hour: number, minute: number, second: number): string {
    return format.replace(/(.)\1*/g, (run) => {
      const pad = (value: number) => String(value).padStart(run.length, '0')
      switch (run[0]) {
        case 'y':
          return run.length === 2 ? pad(year % 100) : pad(year)
        case 'M':
          return pad(month)
        case 'd':
          return pad(day)
        case 'H':
          return pad(hour)
        case 'h':
          return pad(hour % 12 === 0 ? 12 : hour % 12)
        case 'm':
          return pad(minute)
        case 's':
          return pad(second)
        case 'a':
          return hour < 12 ? 'AM' : 'PM'
        default:
          return run
      }
    })
  }
}

const PLURAL_RULES: Partial<Record<Language, Intl.PluralRules>> = {}

/** The index of the brace that closes the one at `open`; -1 when none does. */
function closing(text: string, open: number): number {
  let depth = 0
  for (let i = open; i < text.length; i++) {
    if (text[i] === '{') depth++
    else if (text[i] === '}' && --depth === 0) return i
  }
  return -1
}

/** The branches of a plural or a select: selector → text. */
function branchesOf(spec: string): Record<string, string> {
  const out: Record<string, string> = {}
  let i = 0
  while (i < spec.length) {
    while (i < spec.length && /\s/.test(spec[i])) i++
    const start = i
    while (i < spec.length && spec[i] !== '{' && !/\s/.test(spec[i])) i++
    const selector = spec.substring(start, i)
    while (i < spec.length && /\s/.test(spec[i])) i++
    const close = i < spec.length && spec[i] === '{' ? closing(spec, i) : -1
    if (close < 0) break
    out[selector] = spec.substring(i + 1, close)
    i = close + 1
  }
  return out
}

/** A plain decimal without the zeros that end its fraction (`1.50` → `1.5`, `2.0` → `2`). */
function trimZeros(value: string): string {
  const dot = value.indexOf('.')
  if (dot < 0) return value
  const trimmed = value.replace(/0+$/, '')
  return trimmed.length === dot + 1 ? value.substring(0, dot) : trimmed
}

/**
 * A number as a plain decimal, without exponent or trailing zeros (`12345678.5`, `0.0001`), as `MessageArgs.number`
 * writes it: the digits of its shortest text, its exponent moved into the point.
 */
function plainNumber(value: number): string {
  const text = String(value)
  if (!Number.isFinite(value)) return text
  const e = text.search(/e/i)
  const exponent = e < 0 ? 0 : Number(text.substring(e + 1))
  const negative = text.startsWith('-')
  const mantissa = (e < 0 ? text : text.substring(0, e)).replace('-', '')
  const dot = mantissa.indexOf('.')
  const digits = mantissa.replace('.', '')
  const point = (dot < 0 ? mantissa.length : dot) + exponent
  let whole: string
  let fraction: string
  if (point <= 0) {
    whole = '0'
    fraction = '0'.repeat(-point) + digits
  } else if (point >= digits.length) {
    whole = digits + '0'.repeat(point - digits.length)
    fraction = ''
  } else {
    whole = digits.substring(0, point)
    fraction = digits.substring(point)
  }
  const w = whole.replace(/^0+/, '') || '0'
  const f = fraction.replace(/0+$/, '')
  const out = f ? `${w}.${f}` : w
  return negative && out !== '0' ? `-${out}` : out
}
