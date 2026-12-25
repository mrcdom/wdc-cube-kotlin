package br.com.wdc.store.presentation

/** The keys the Store keeps in the client's stores ([StoreApplication.clientSessionStore], [StoreApplication.clientPersistentStore]). */
object StorageKeys {

    /**
     * The persistent token of the last sign-in, in the persistent store's secure view: it opens a new session on the
     * next run ([StoreSession.resume]). Nothing else of the session is kept: its tokens live as long as the app.
     */
    const val AUTH_TOKEN = "auth.token"

    /** The cart, in the session store: it survives a page reload, not the end of the session. */
    const val CART = "cart"
}
