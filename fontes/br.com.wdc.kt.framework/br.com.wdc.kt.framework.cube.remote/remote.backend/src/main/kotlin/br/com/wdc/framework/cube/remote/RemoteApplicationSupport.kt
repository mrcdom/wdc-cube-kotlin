package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.gson.JsonExtensibleObjectOutput
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.framework.cube.ChosenFile
import br.com.wdc.framework.cube.ClientHost
import br.com.wdc.framework.cube.ClientInputException
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubePlace
import br.com.wdc.framework.cube.Download
import br.com.wdc.framework.cube.HistoryReplace
import br.com.wdc.framework.cube.Scope
import com.google.gson.stream.JsonWriter
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.io.StringWriter
import java.nio.ByteBuffer
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The work of a remote session, held by its [RemoteApplication]: it is the rendering technology of the remote client.
 *
 * - **Views.** One [RemoteViewImpl] per scope drawn, made the first time a scope that holds it is written; the client
 *   component that paints it is the one its class declares (`CLASS_ID`, [classIdOf]); a class that declares the id of
 *   another one, or the browser's, is refused when drawn ([viewOf]). A view no longer referred to
 *   is released, and its id goes to the client in `releasedViews`.
 * - **The protocol** ([RemoteProtocol]). The [RemoteDispatcher] runs each connection's handshake — it checks the
 *   client's `protocol` version and agrees the connection's key ([RemoteDataSecurity]) — and hands the session the
 *   connection and its key ([acceptHandshake], [begin]). Each client message after it ([sendResponse]): what the user
 *   typed (`Scope.sync`), the events (`Scope.dispatch`), then the answer — the scopes of the dirty views, the signed
 *   address when it was published again or changed, and the host's `serverKey` and version after a handshake.
 *   Nothing is read before a handshake the dispatcher accepted. Changes made outside a message, and what a message's
 *   events change while they run (ADR 0074), go out at the registry's next flush ([flushDirtyViews]).
 * - **The history.** The address the client shows carries a signature ([RemoteAppSecurity.sign]); an address
 *   with a wrong one is not followed ([safeGo]).
 * - **The browser tab** ([browser], [RemoteBrowserPresenter]), the top view, around the application's root scope.
 * - **The connection.** The dispatcher hands each message after the handshake over with the connection it came on
 *   ([receive]); the connection becomes the session's with its handshake, and stops being it when it closes
 *   ([detach]) or another one takes its place. A new connection gets every view again.
 * - **Life.** [lifeSpan] (its registry's [RemoteApplicationRegistry.sessionLifeSpan]) without a message and without an
 *   open socket, and the registry releases it; a session that does not outlive its connection, [GRACE_AFTER_DROP]
 *   once its socket closed ([shortenLife]).
 *
 * @param app the application whose presenters it draws
 * @param content the application's root scope: what the browser tab shows
 * @param security the host's signatures: of this session's id, and of the addresses it hands its client
 */
class RemoteApplicationSupport(
    val id: String,
    private val app: CubeApplication,
    content: Scope,
    /** The host's signatures, the registry's: a session signed with another key would refuse its own addresses. */
    val security: RemoteAppSecurity,
) : RemoteViewHost {

    companion object {
        private val LOG = Log.getLogger("RemoteApplicationSupport")

        /** How long a session lives without a message (each one, or a connected socket, extends it). */
        val DEFAULT_LIFE_SPAN: Duration = 3.minutes

        /**
         * How long a session that does not outlive its connection ([RemoteApplication.keepsSessionWithoutConnection])
         * waits for its client once its socket closed: a network that drops for a moment does not cost the page its
         * session, nor its place on a host with a limit to them ([RemoteApplicationRegistry.maxSessions]).
         */
        val GRACE_AFTER_DROP: Duration = 30.seconds

        /** Each scope class's `CLASS_ID`, read once. */
        private val CLASS_IDS = object : ClassValue<String>() {
            override fun computeValue(type: Class<*>): String = try {
                type.getField("CLASS_ID").also { it.trySetAccessible() }.get(null) as String
            } catch (caught: ReflectiveOperationException) {
                throw IllegalStateException("${type.name} declares no CLASS_ID (a const val of its companion)", caught)
            } catch (caught: ClassCastException) {
                throw IllegalStateException("${type.name} declares no CLASS_ID (a const val of its companion)", caught)
            }
        }

        /**
         * The id of the client component that draws a scope of [type]: the `CLASS_ID` it declares, a `const val` of its
         * companion.
         */
        fun classIdOf(type: Class<*>): String = CLASS_IDS.get(type)
    }

    /** The scope class each `CLASS_ID` was first drawn under, the browser's included; under [scopeViews]' lock. */
    private val classOfId = hashMapOf(BrowserScope.CLASS_ID to BrowserScope::class.java.name)

    /**
     * How long the session lives without a message and without an open socket: its registry's
     * ([RemoteApplicationRegistry.sessionLifeSpan]), given as it takes the session.
     */
    @Volatile
    internal var lifeSpan: Duration = DEFAULT_LIFE_SPAN

    /** The registry that holds this session; it flushes the changes made outside a client message. */
    @Volatile
    internal var registry: RemoteApplicationRegistry? = null

    /** When this session expires if no message comes (epoch millis). */
    @Volatile
    internal var expireMoment: Long = System.currentTimeMillis() + lifeSpan.inWholeMilliseconds

    /** The session's cipher for sensitive values (the client starts it with its `clientKey`). */
    val dataSecurity = RemoteDataSecurity(id)

    /**
     * What the session keeps in the user's browser: changed here, it goes to the client in the next message; the
     * client gives it back in its first message after a handshake, to a session being made.
     */
    val clientStorage = RemoteClientStorage(dataSecurity).also { it.onChange = { changed() } }

    /** The files the application reads from its client, asked in the next message. */
    private val clientFiles = RemoteClientFiles { changed() }

    /** The downloads the session's scopes offered its client. */
    private val downloads = RemoteDownloads(id, security)

    /** The next client message is the first after a handshake: the one that brings what the client kept. */
    private var storageDue = false

    /** Where the client was when the session was made: it goes there with the first message after the handshake. */
    private var startPath: String? = null
    private var startDue = false

    /** The message that started the session is answered, even when nothing changed: the client learns where it is. */
    private var creationAnswerDue = false

    /**
     * The session goes where the client is ([path], the handshake's) with the first message after the handshake: that
     * one brings what the client kept in its storage, which the first navigation may read (a sign-in kept from an
     * earlier visit), and may say a newer place (the browser's start event).
     */
    internal fun startFrom(path: String?) {
        startPath = path
        startDue = true
    }

    /** The host's public key of the last handshake, until an answer carries it to the client. */
    private var pendingServerKey: String? = null

    private val connectionLock = Any()

    /** Let go of, with no connection ([claimIfIdle]): a connection that comes now finds it gone. */
    private var claimed = false

    /**
     * The client's connection, when there is one. Setting it is [attach] (or, with `null`, letting go of whichever is
     * attached); the transport uses [attach] and [detach], which tell it what happened.
     */
    var wsSession: WebSocketConnection?
        get() = connection
        set(value) {
            if (value == null) synchronized(connectionLock) { connection = null } else attach(value)
        }

    @Volatile
    private var connection: WebSocketConnection? = null

    /**
     * The address of the client ([WebSocketConnection.clientIp]) of the connection attached, or of the last one while
     * none is: an action that ends after its socket closed still knows whom it ran for. `null` when no connection that
     * knew it was ever attached. An action run in this process gets an address only from the application
     * (`LocalActionRunner`'s `clientAddress`), which may give this one.
     */
    val clientAddress: String? get() = connection?.clientIp ?: lastClientAddress

    @Volatile
    private var lastClientAddress: String? = null

    /**
     * The client address the session was made for ([RemoteApplicationRegistry.getOrCreate]), set in the same step as
     * the registry's check of that address's share, before any connection is attached: what the share counts. `null`
     * for a session made with no address.
     */
    @Volatile
    internal var madeFor: String? = null

    /** [clientAddress], or `127.0.0.1` when there is none: for the log. */
    val clientIp: String get() = clientAddress ?: "127.0.0.1"

    /**
     * Attaches the client's connection: where the answers and the flushes go from now on. `false` when the session
     * was let go of meanwhile ([claimIfIdle]) — the caller then makes the session anew.
     */
    fun attach(connection: WebSocketConnection): Boolean {
        val replaced: Boolean
        synchronized(connectionLock) {
            if (claimed) return false
            replaced = this.connection.let { it != null && it !== connection }
            this.connection = connection
            connection.clientIp?.let { lastClientAddress = it }
        }
        // a file a read was waiting for came on the connection replaced: it will not come
        if (replaced) clientFiles.failAll("the connection was replaced")
        // what changed while there was no connection goes out at the next flush
        if (dirtyViewMap.isNotEmpty()) registry?.enqueueDirty(this)
        return true
    }

    /**
     * Lets go of [connection], if it is still the one attached. A connection that closes after a newer one took its
     * place — the client reconnected before the old one's close came — leaves the newer one attached.
     *
     * @return whether it was attached, and now none is
     */
    fun detach(connection: WebSocketConnection): Boolean {
        synchronized(connectionLock) {
            if (this.connection !== connection) return false
            this.connection = null
        }
        clientFiles.failAll("the connection ended")
        return true
    }

    /**
     * Marks the session let go of if no connection holds it — in one step with [attach], so a reconnection attaching
     * at that moment either keeps the session or finds it gone, never attaches to one being released.
     *
     * A connection that is closed holds nothing: its close may have come before it was attached (a handshake still
     * running when the socket went away, or when another one took its place), and then nothing would ever detach it.
     *
     * @return whether it was idle, and is now let go of: the caller releases it
     */
    fun claimIfIdle(): Boolean = synchronized(connectionLock) {
        if (claimed) return false
        val attached = connection
        if (attached != null) {
            if (attached.isOpen) return false
            connection = null
        }
        claimed = true
        true
    }

    private val dirtyViewMap = ConcurrentHashMap<String, RemoteViewImpl<*>>()

    /** The views the client knows, by instance id: where its events go. */
    private val viewMap = ConcurrentHashMap<String, RemoteViewImpl<*>>()

    /** The view of each scope drawn for the client, until it is released. */
    private val scopeViews: MutableMap<Scope, RemoteViewImpl<*>> = Collections.synchronizedMap(IdentityHashMap())

    /** The ids of the views released since the last message: the client drops them. */
    private val releasedViews = ConcurrentLinkedQueue<String>()

    /**
     * Whether the next answer carries every live view (`activeViews`): after a handshake, what went to the connection
     * before — the views it released among it — may never have arrived, and the client drops the ones not listed.
     */
    @Volatile
    private var activeViewsDue = false
    private var lastRequestId: Long = 0L

    /**
     * The last client request this session ran. A request is run once: one that comes again — sent before a socket
     * dropped and sent anew on the next — is not read again, and the handshake's answer tells the client up to where
     * it can drop its queue. The handshake of a new page ([isNewPage]) counts from the start again.
     */
    private var processedRequestId: Long = -1L

    /**
     * The address the client shows, signed: sent as "uri" in the first message after it was published again (a
     * navigation, an action, a load's answer), after it changed, and after a handshake. A message that answers nothing
     * the user did (a keep-alive, a push of views alone) leaves it out, so a client tells by it that the message follows
     * a step of the user's, and holds it while loads are pending.
     */
    @Volatile
    var uri: String? = null
        private set

    /**
     * How many times the address was published: a message carries it when it was published since the last one that
     * did ([sentPublications]), even if it is the same. A count, not a flag, so that a write off the turn that read it
     * never takes a publication made while it was written as given.
     */
    @Volatile
    private var publications = 0L

    /** The publications the last message that carried the address had seen. */
    private var sentPublications = 0L

    /**
     * The last publication whose address takes the place of the history's current entry, and what it does to the
     * history ([CubeApplication.replaceHistoryEntry], [CubeApplication.replaceHistoryEntries]): a message that
     * carries a publication up to it, and after the one the last message carried, says so (`uriReplace`, and
     * `uriReplaceUnder` with the names of the places under the place it names). One value, written in the turn of the
     * actions and read once per message, so a message never pairs one publication's number with another's mark.
     */
    @Volatile
    private var replacing = Replacing(0L, HistoryReplace.CURRENT)

    /** A marked publication: its number and its mark. */
    private class Replacing(val publication: Long, val replace: HistoryReplace)

    /** The address the last message carried; `null` after a handshake, so that the new connection gets it. */
    private var lastSentUri: String? = null
    private var instanceIdGen: Int = 1

    /** The browser tab: its scope's view is the client's top view ("<CLASS_ID>:0"). */
    val browser: RemoteBrowserPresenter = RemoteBrowserPresenter(app, this, content)

    /** The browser's view: every other view is asked for by the view that holds its scope. */
    val browserView: RemoteViewImpl<*> = viewOf(browser.scope)

    // :: Life

    /** Gives the session [lifeSpan] more, from now. */
    fun extendLife() {
        waitsAfterDrop = false
        expireMoment = System.currentTimeMillis() + lifeSpan.inWholeMilliseconds
    }

    /**
     * Whether the session's life was cut to the wait for its client ([shortenLife]) and not given back since: one
     * that came to outlive its connection meanwhile (a sign-in that ended after the drop) gets its whole life.
     */
    @Volatile
    internal var waitsAfterDrop = false
        private set

    /**
     * Leaves the session at most [span] more, from now: its socket closed, and it does not outlive its connection. The
     * registry's cleanup releases it once past it, unless its client connected again.
     */
    fun shortenLife(span: Duration = GRACE_AFTER_DROP) {
        waitsAfterDrop = true
        expireMoment = minOf(expireMoment, System.currentTimeMillis() + span.inWholeMilliseconds)
    }

    /** Whether the session is past its life at [now] (epoch millis). */
    fun isExpired(now: Long): Boolean = expireMoment < now

    private val releaseDone = AtomicBoolean(false)

    /**
     * Where the [client host][clientHost] runs the calls of a delivery: blocking I/O, off the turn of the actions.
     * Cancelled with the session.
     */
    private val offTurn = CoroutineScope(
        SupervisorJob() + Dispatchers.IO +
            CoroutineExceptionHandler { _, failure -> LOG.error("A call off the turn failed", failure) }
    )

    /** Whether the session was let go of ([release]). */
    internal val isReleased: Boolean get() = releaseDone.get()

    /**
     * Lets go of the application once, whatever comes to it first (a close, the expiry, its client gone elsewhere):
     * the session first, which leaves the registry with it, then [releaseApp], which releases the application itself
     * (its presenters, what it holds on the server). A session whose release fails still has its application
     * released. The application's [RemoteApplication.release] calls it: `remote.release { super.release() }`.
     */
    fun release(releaseApp: () -> Unit) {
        val first = try {
            releaseSession()
        } catch (caught: Exception) {
            // it was let go of: what failed in it does not keep the application from being released
            LOG.error("Releasing remote session {}", RemoteAppSecurity.logName(id), caught)
            true
        }
        if (!first) return
        try {
            releaseApp()
        } catch (caught: Exception) {
            LOG.error("Releasing remote session {}", RemoteAppSecurity.logName(id), caught)
        } finally {
            // the release of its calls may have marked it for a flush again
            registry?.forget(this)
        }
    }

    /**
     * Lets go of the session — once: the calls off the turn its host started stop, the files asked for fail, the
     * browser's view (and with it every view) and the browser are released, and the session leaves the registry.
     *
     * @return `true` the first time; `false` when it was released already, and the caller has nothing to do
     */
    private fun releaseSession(): Boolean {
        if (!releaseDone.compareAndSet(false, true)) return false
        try {
            offTurn.cancel()
            clientFiles.failAll("the session was released")
            browserView.release()
            browser.release()
        } finally {
            registry?.forget(this)
            LOG.debug("Session released: {}", RemoteAppSecurity.logName(id))
        }
        return true
    }

    /**
     * The client as its application's hooks see it ([CubeApplication.useHost]): the calls of a delivery on this
     * session's I/O scope, the files and the ciphered values from this connection, what the browser keeps, the address
     * and the client's network address.
     */
    fun clientHost(): ClientHost = object : ClientHost {
        override fun startOffTurn(call: suspend () -> Unit) {
            offTurn.launch { call() }
        }

        /** The actions block on the database: with the calls of the deliveries, and cancelled with the session. */
        override val launchScope: CoroutineScope get() = offTurn

        override fun requestClientFile(file: ChosenFile, limit: Long, head: Boolean): suspend () -> ByteArray =
            this@RemoteApplicationSupport.requestClientFile(file, limit, head)

        override fun deliveriesSettled() = this@RemoteApplicationSupport.deliveriesSettled()

        override fun decipherClientValue(text: String): String = dataSecurity.b64Decipher(text)

        override fun sessionStore(): ClientStorage = clientStorage.session()

        override fun persistentStore(): ClientStorage = clientStorage.persistent()

        override fun updateHistory() = this@RemoteApplicationSupport.updateHistory()

        override fun clientAddress(): String? = this@RemoteApplicationSupport.clientAddress
    }

    // :: Views

    override fun nextInstanceId(): Int = instanceIdGen++

    override fun viewOf(scope: Scope): RemoteViewImpl<*> {
        var made: RemoteViewImpl<*>? = null
        val view = synchronized(scopeViews) {
            scopeViews.getOrPut(scope) {
                newView(scope).also { made = it }
            }
        }
        made?.let {
            viewMap[it.instanceId] = it
            scope.setUpdater(it.updater)
            // the first drawing
            markDirty(it)
        }
        return view
    }

    private fun newView(scope: Scope): RemoteViewImpl<*> {
        if (scope is BrowserScope) return RemoteViewImpl(BrowserScope.CLASS_ID, this, scope, instanceId = 0)
        return RemoteViewImpl(requireOwnClassId(scope.javaClass), this, scope)
    }

    /**
     * The `CLASS_ID` of [type], refused when another class drew under it, the browser's included: the client draws a
     * view by the component registered under its id, so it would draw this one with the other's.
     */
    private fun requireOwnClassId(type: Class<*>): String {
        val classId = classIdOf(type)
        val first = classOfId.putIfAbsent(classId, type.name)
        check(first == null || first == type.name) {
            "${type.name} declares the CLASS_ID $classId of $first: each scope needs its own"
        }
        return classId
    }

    override fun forgetView(view: RemoteViewImpl<*>) {
        scopeViews.remove(view.scope, view)
        dirtyViewMap.remove(view.instanceId, view)
    }

    override fun removeView(instanceId: String) {
        dirtyViewMap.remove(instanceId)
        if (viewMap.remove(instanceId) != null) releasedViews.add(instanceId)
    }

    override fun markDirty(view: RemoteViewImpl<*>) {
        if (view.released) return
        dirtyViewMap[view.instanceId] = view
        changed()
    }

    /** A view or the client's storage changed: the next write carries it. */
    private fun changed() {
        registry?.enqueueDirty(this)
        // while a message's events run, what they change goes at once: the user sees the action's progress
        if (dispatching) registry?.flushSoon(this)
    }

    /** When the registry last flushed this session at once ([RemoteApplicationRegistry.flushSoon]). */
    @Volatile
    internal var lastFlushSoonNanos: Long = System.nanoTime() - RemoteApplicationRegistry.FLUSH_SOON_GAP_NANOS

    // :: The client's files

    /**
     * Asks the client for a file the user chose, in the next message, and answers the call that waits for it: the
     * application's `requestClientFile` hands its requests here.
     */
    fun requestClientFile(file: ChosenFile, limit: Long, head: Boolean): suspend () -> ByteArray =
        clientFiles.request(file, limit, head)

    /** A binary frame of the client's: a piece of a file asked for ([RemoteClientFiles]). */
    fun receiveFile(frame: ByteBuffer) = clientFiles.receive(frame)

    // :: Downloads

    /** The address, relative to the session's, of a download a scope offers ([RemoteDownloads]). */
    override fun downloadUrlOf(download: Download): String = downloads.urlOf(download, System.currentTimeMillis() / 1000)

    /** The download an address of this session's names, while it has not expired; `null` otherwise. */
    fun findDownload(downloadId: String, expiresAt: String, signature: String): Download? =
        downloads.find(downloadId, expiresAt, signature, System.currentTimeMillis() / 1000)

    /** The content of a download being fetched, read on the caller's thread (a request's), off the turn of the actions. */
    fun downloadContent(download: Download): ByteArray = runBlocking { download.content() }

    /** The download was fetched: what waits for it ([br.com.wdc.framework.cube.Scope.downloadProp]) runs, as an action. */
    fun downloadFetched(download: Download) {
        runBlocking { app.runAction { download.fetched() } }
    }

    /** A snapshot of the views alive, for what applies to all of them. */
    fun liveViews(): List<RemoteViewImpl<*>> = synchronized(scopeViews) { scopeViews.values.toList() }

    /** Sends every view again, whole (the client lost track of them: a view it named is gone, or it started over). */
    fun updateAllViews() {
        liveViews().forEach {
            it.resend()
            markDirty(it)
        }
    }

    // :: History

    /**
     * The address changed: the next message carries it, signed. The application's `updateHistory()` calls this, in the
     * turn of the actions (at the end of an action, and of a navigation's commit or rollback). The address is read
     * here: it is the presenters' code (their `publishParameters`), which never runs beside an action, and a write
     * off the turn only takes what was read. An address that cannot be read keeps the one before.
     */
    fun updateHistory() {
        // taken before the address is read: a read that fails does not leave the mark to a later address
        val replace = app.takeHistoryReplacement()
        val address = try {
            val intent = app.newIntent()
            if (intent.place == null) intent.place = rootOfTheApp()
            intent.setParameter("sign", sign(intent))
            intent.toString()
        } catch (e: Exception) {
            LOG.error("Session ${RemoteAppSecurity.logName(id)}: the address could not be read", e)
            return
        }
        uri = address
        // one writer: the turn of the actions
        val publication = publications + 1
        if (replace != null) {
            replacing = Replacing(publication, replace)
        }
        publications = publication
    }

    /** The root of the application's places, where an address that names none goes; `null` for one without places. */
    private fun rootOfTheApp(): CubePlace? = app.places.firstOrNull { it.isRoot }

    /** Navigates to [path] if its signature is the host's; otherwise stays where it is, and the client is corrected. */
    suspend fun safeGo(path: String?) {
        val intent = CubeIntent.parse(path ?: "")
        if (intent.place == null) intent.place = rootOfTheApp()

        val actualSignature = intent.removeParameter("sign")?.toString() ?: ""
        // compared in constant time: the time an answer takes says nothing of how much of a forged signature was right
        if (!security.verifyAddress(intent.toString(), actualSignature)) {
            updateHistory()
            val current = app.newIntent()
            if (current.place == null) current.place = rootOfTheApp()
            app.flip(current)
        } else {
            app.flip(intent)
        }
    }

    private fun sign(intent: CubeIntent): String = security.signAddress(intent.toString())

    // :: Protocol

    /**
     * One message at a time per session: a client message and its answer ([sendResponse]), or a flush of what changed
     * outside one ([flushDirtyViews]). The flush only tries it, so that a slow action holds back its own session,
     * not the flush of every other; finding it taken while the events run, it writes their progress under [writeLock]
     * alone.
     */
    private val messageLock = ReentrantLock()

    /**
     * One write at a time: the answer to a message and a flush both take the dirty views and write them. A flush may
     * write while a message's events run ([dispatching]), so the client sees an action's progress (the login's
     * "loading") before its answer; a view born while a scope is written goes in the write that refers to it.
     */
    private val writeLock = ReentrantLock()

    /**
     * The events of a client message are running: a flush may send what they changed so far, with the address when
     * it changed and whether loads are on their way, but not compute the presenters' derived fields, which a
     * navigation halfway would get wrong; the answer computes them once the events are done. Not during a handshake,
     * nor while the session starts: the client gets nothing before their answers.
     */
    @Volatile
    private var dispatching = false

    /** The derived fields wait for a turn of the actions an action held when the last write was made. */
    @Volatile
    private var computedDue = false

    /**
     * A message after the handshake that came on [connection], as [RemoteDispatcher] hands it over: read only if that
     * connection is the session's — a message of a connection another one replaced, or of one that closed meanwhile,
     * is not read. A connection becomes the session's only in its handshake, which the dispatcher runs
     * ([acceptHandshake], [begin]): a handshake is never handed here.
     *
     * @return `false` when the session was let go of meanwhile ([claimIfIdle]): the caller makes it anew
     * @throws IllegalArgumentException if [request] is a handshake ([RemoteProtocol.isHandshake])
     */
    @Throws(IOException::class)
    fun receive(connection: WebSocketConnection, request: Map<String, Any?>): Boolean = messageLock.withLock {
        require(!RemoteProtocol.isHandshake(request)) { "A handshake goes through the RemoteDispatcher" }
        if (this.connection !== connection) return !isClaimed()
        sendResponse(request)
        true
    }

    private fun isClaimed(): Boolean = synchronized(connectionLock) { claimed }

    /** Whether [connection] is the one attached. */
    internal fun isAttached(connection: WebSocketConnection): Boolean = this.connection === connection

    /**
     * Takes what the user typed into the scopes of the views, before the events of the same message: each view's form
     * fields that go with the next event ([Scope.sync]). Answers the views whose form data was not taken: their events
     * in the same message do not run, since they would read the values from before.
     */
    private suspend fun syncForms(request: Map<String, Any?>): Set<String> {
        val refused = HashSet<String>()
        for ((key, value) in request) {
            val view = viewMap[key] ?: continue
            @Suppress("UNCHECKED_CAST")
            val formData = value as? Map<String, Any?> ?: continue
            try {
                view.syncClientToServer(formData)
            } catch (e: ClientInputException) {
                // what the client sent cannot be taken: discarded, and the view drawn again as it is
                discarded("form data of $key", e)
                view.redraw()
                refused += key
            } catch (e: Throwable) {
                // the application's own failure: told as one of an event is, and the message goes on
                app.alertUnexpectedError(LOG, "During the form data of $key", e)
                view.redraw()
                refused += key
            }
        }
        return refused
    }

    /**
     * Runs a client message after the handshake, of the connection attached ([receive] decides which connection that
     * is) — what the user typed and then the events — and answers it.
     *
     * @throws IllegalArgumentException if [request] is a handshake, which the [RemoteDispatcher] runs
     * @throws IllegalStateException if no handshake was accepted: nothing is read before one
     */
    @Throws(IOException::class)
    fun sendResponse(request: Map<String, Any?>) {
        require(!RemoteProtocol.isHandshake(request)) { "A handshake goes through the RemoteDispatcher" }
        messageLock.withLock {
            check(protocolAccepted) { "No handshake was accepted: nothing is read before one" }
            try {
                val ranEvents = try {
                    runBlocking { dispatch(request) }
                } finally {
                    dispatching = false
                }
                // at once, also while an action outside a message holds the turn (a load's answer): the derived
                // fields alone wait for it ([inTheTurnIfFree])
                respond(request = request, ranEvents = ranEvents)
            } catch (e: Exception) {
                throw ResponseNotSent(e)
            }
        }
    }

    /**
     * Sends the answer to [requestId], with [views] in it, to the client, or a write outside an answer under the id of
     * the last request answered. Without the [screen] (a navigation is under way), it carries neither views nor the
     * views released, the live ones or the address. Nothing is taken as given before the answer goes: when building it
     * or sending it fails, the host owes the client what it owed before — its key and version after a handshake, the
     * address, the views it released, what it said about the loads on their way — and every view the answer held, the
     * ones found while writing it included, waits for the next one, whole.
     *
     * A write off the turn of the actions may meet a navigation that starts while it is built: then the message does
     * not go, everything waits for the flush after the navigation, and this returns `false`. [navigations] is the count
     * the caller read before it checked that no navigation was under way, so that one that starts after the check and
     * ends before the message is sent is still seen.
     */
    internal fun send(
        ws: WebSocketConnection,
        requestId: Long,
        views: List<RemoteViewImpl<*>>,
        screen: Boolean = true,
        navigations: Long = app.navigationsStarted,
    ): Boolean {
        val serverKey = pendingServerKey
        val protocol = pendingProtocol
        // a navigation accepted (or tried) since the last message, or an address that changed: the client follows it,
        // and holds the screen while the loads it started are on their way (`pending`)
        val published = publications
        val address = if (screen) uri?.takeIf { published != sentPublications || it != lastSentUri } else null
        val marked = replacing
        val replaces = address != null && marked.publication > sentPublications && marked.publication <= published
        val announced = pendingAnnounced
        // not in the answer to the handshake of a session not started: the views it lists are the ones the start
        // answer brings, under ids a session made anew hands out again — listed before them, the client would take
        // its old views of those ids for released ones
        val active = screen && activeViewsDue && !startDue
        if (active) activeViewsDue = false
        // the views released up to the end of the writing: a scope written lets go of the views it no longer holds
        val released = ArrayList<String>()
        // the views this answer takes from the dirty ones: those given, and those found while writing them
        val taken = ArrayList<RemoteViewImpl<*>>(views)
        // what changed in the client's storage; not in the handshake's answer, which gives the client the key it needs
        val storage = if (serverKey == null) clientStorage.takeChanges() else null
        // the files the application reads, each asked once; not in the handshake's answer either
        val files = if (serverKey == null) clientFiles.takeDue() else emptyList()
        try {
            val text = answer(
                requestId = requestId,
                views = views,
                serverKey = serverKey,
                protocol = protocol,
                address = address,
                replace = marked.replace.takeIf { replaces },
                released = released,
                taken = taken,
                storage = storage,
                files = files,
                activeViews = active,
                screen = screen,
            )
            if (screen && (app.isNavigating || app.navigationsStarted != navigations)) {
                putBack(taken, released, active, storage, announced)
                clientFiles.putBack(files)
                registry?.enqueueDirty(this)
                return false
            }
            ws.sendText(text)
        } catch (e: Exception) {
            putBack(taken, released, active, storage, announced)
            clientFiles.putBack(files)
            throw e
        }
        if (pendingServerKey == serverKey) pendingServerKey = null
        if (protocol) pendingProtocol = false
        if (address != null) {
            lastSentUri = address
            sentPublications = published
        }
        return true
    }

    /** What a message that did not go held, owed again: whole, since a patch the client did not get would leave it short. */
    private fun putBack(
        taken: List<RemoteViewImpl<*>>,
        released: List<String>,
        active: Boolean,
        storage: Map<String, Map<String, String?>>?,
        announced: Boolean,
    ) {
        taken.forEach {
            if (!it.released) {
                it.resend()
                dirtyViewMap[it.instanceId] = it
            }
        }
        releasedViews.addAll(released)
        if (active) activeViewsDue = true
        storage?.let(clientStorage::putBack)
        pendingAnnounced = announced
    }

    /**
     * Sends the views that changed outside the answer to a client message (the registry's flush), with the id of the
     * last request answered: the client never takes it for the answer to one still running. While a message's events
     * run, it sends what they changed so far — an action's progress — with the address and
     * `pending`, as any message, but without the derived fields, which the answer computes. Outside a message, what
     * changed goes at once too, also while an action no message started holds the turn (a load's answer): the business
     * tells its status as it happens. Only the derived fields, the presenters' code, wait for the turn
     * ([inTheTurnIfFree]). While the session is busy otherwise (a handshake, its start, an answer being written), the
     * flush waits for the next one.
     */
    fun flushDirtyViews() {
        if (messageLock.tryLock()) {
            try {
                writeLock.withLock { inTheTurnIfFree { computed -> flush(computed = computed) } }
            } finally {
                messageLock.unlock()
            }
        } else if (dispatching && writeLock.tryLock()) {
            try {
                // the events may have ended meanwhile: then their answer, waiting for this write, takes what is left
                if (dispatching) flush(computed = false, progress = true)
            } finally {
                writeLock.unlock()
            }
        } else {
            registry?.enqueueDirty(this)
        }
    }

    /** @return whether no derived field is owed after it: it computed them, or none were owed */
    private fun flush(computed: Boolean, progress: Boolean = false): Boolean {
        // a session not started yet has no screen to show: its first message starts it, and its answer shows it
        if (!protocolAccepted || startDue || creationAnswerDue) return true
        // read before the check: a navigation that starts after it is seen by [send], even one that already ended
        val navigations = app.navigationsStarted
        // a navigation halfway shows a screen half built, or one its failure will undo — one a message runs, or one
        // run off the turn of the messages (an action the server started): the flush waits for it to end, and then
        // the screen goes with the address and `pending`, so the client holds it as it holds an answer
        if (app.isNavigating) {
            registry?.enqueueDirty(this)
            return false
        }
        val settle = !progress && settleDue()
        val owed = computed && computedDue
        if (dirtyViewMap.isEmpty() && !settle && !clientStorage.hasChanges() && !clientFiles.hasRequestsDue() && !owed) return true
        val ws = wsSession ?: return false

        // in the turn, the derived fields first: what they change goes in this write
        if (computed) commitComputedState()
        val views = takeDirtyViews()
        if (views.isEmpty() && !settle && !clientStorage.hasChanges() && !clientFiles.hasRequestsDue()) return true

        send(
            ws = ws,
            requestId = lastRequestId,
            views = views,
            navigations = navigations,
        )
        return true
    }

    // :: Loads off the turn (protocol: pending)

    /** The last message told the client that more is coming (`"pending": true`). */
    @Volatile
    private var pendingAnnounced = false

    /**
     * Every counted load the application started off the turn ([br.com.wdc.framework.cube.Delivery], not complementary)
     * has been answered: when
     * the client was told more is coming, the next flush tells it nothing is, even with no view changed. The
     * application calls it from its `deliveriesSettled()`.
     */
    fun deliveriesSettled() {
        if (pendingAnnounced) registry?.enqueueDirty(this)
    }

    /** The client was told more is coming, and nothing is any more. */
    private fun settleDue(): Boolean = pendingAnnounced && app.deliveriesPending == 0

    /**
     * The language and time zone the message tells (`"locale": {"language", "timeZone"}`), given to the application;
     * a value that is no text is not told.
     */
    private suspend fun takeLocale(request: Map<String, Any?>) {
        val locale = request["locale"] as? Map<*, *> ?: return
        val language = locale["language"] as? String
        val timeZone = locale["timeZone"] as? String
        if (language != null || timeZone != null) app.setClientLocale(ClientLocale(language, timeZone))
    }

    /** Whether the dispatcher accepted a handshake ([acceptHandshake], [begin]): before it, nothing is read. */
    @Volatile
    private var protocolAccepted = false

    /** The answer to the handshake carries the version too. */
    private var pendingProtocol = false

    /**
     * Reads [request], a message after the handshake: what the client kept, when it is the first; the session's start,
     * when it is the one the session is made from; otherwise what the user typed and then the events.
     *
     * @return whether it brought events under an id not run before: such a request is answered even if nothing changed
     */
    private suspend fun dispatch(request: Map<String, Any?>): Boolean {
        val requestId = RemoteProtocol.requestIdOf(request["requestId"])

        // the client's language and time zone, before anything else in the message runs
        takeLocale(request)

        // what the client kept, in its first message after a handshake: before what the user typed and the events,
        // which may read it (a sign-in kept from an earlier visit)
        if (storageDue) {
            storageDue = false
            val storage = request["storage"]
            if (storage != null) clientStorage.loadFromClient(storage) else clientStorage.noneFromClient()
        }
        if (startDue) {
            startDue = false
            creationAnswerDue = true
            try {
                // in the turn, as every navigation: the address it reads is the presenters' code
                app.runAction { safeGo(RemoteApplicationRegistry.initialPath(request) ?: startPath) }
            } catch (caught: Exception) {
                // a session that cannot start is not kept: the transport closes its socket (1011), and the page
                // connects again to make it
                LOG.error("Starting session {}", RemoteAppSecurity.logName(id), caught)
                app.release()
                throw caught
            }
            // the message the session was made from goes where its address says, and no further: what the user typed
            // and the events in it (the page's start, -1, which would navigate again) were aimed at the session the
            // page asked for, and that navigation made it. It is answered as a request carried out, so the client
            // neither waits for it nor sends it again
            if (requestId != null && requestId > processedRequestId) processedRequestId = requestId
            return false
        }

        // a request already run (sent again after a socket dropped) is not read again
        if (requestId != null) {
            if (requestId <= processedRequestId) return false
            processedRequestId = requestId
        }

        // from here on, a flush may show what the events change so far (an action's progress)
        dispatching = true

        // what the user typed, before the events — as an action of the application: never in the middle of a navigation
        // that runs as one, which a failure would undo along with what the user typed. A message with no form data
        // syncs nothing, and does not wait for the turn of the actions; a keep-alive may carry the fields kept for the
        // next event, which are taken then. A view whose form data was not taken runs none of its events here
        val refused = if (request.any { (key, value) -> value is Map<*, *> && viewMap.containsKey(key) }) {
            app.runAction { syncForms(request) }
        } else {
            emptySet()
        }

        val events = (request["event"] as? List<*>)?.filterIsInstance<String>()
        if (events.isNullOrEmpty()) return false

        // the same event more than once in a message runs once, with the count
        val counted = LinkedHashMap<String, Int>(events.size)
        events.forEach { counted[it] = (counted[it] ?: 0) + 1 }

        var viewNotFound = false
        for ((rawEvent, count) in counted) {
            val pos = rawEvent.lastIndexOf(':')
            if (pos == -1) continue
            val viewId = rawEvent.substring(0, pos)
            // <view-id>:<instance-id>:<event-code>; an item out of that shape is the client's mistake: it is skipped
            val eventCode = rawEvent.substring(pos + 1).toIntOrNull()
            val rawForm = request[viewId]
            if (eventCode == null || rawForm != null && rawForm !is Map<*, *>) {
                LOG.debug("Session {}: skipping a malformed event", RemoteAppSecurity.logName(id))
                continue
            }
            val view = viewMap[viewId]
            if (view == null) {
                viewNotFound = true
                continue
            }
            if (viewId in refused) {
                LOG.debug("Session {}: skipping an event of a refused form", RemoteAppSecurity.logName(id))
                continue
            }
            try {
                @Suppress("UNCHECKED_CAST")
                val formData = (rawForm as? Map<String, Any?>) ?: emptyMap()
                view.submit(eventCode, count, formData)
            } catch (e: ClientInputException) {
                // the client sent what the view cannot take: discarded, the view drawn again as it is
                discarded("event $rawEvent", e)
                view.redraw()
            } catch (e: Throwable) {
                app.alertUnexpectedError(LOG, "During the event $rawEvent", e)
                view.redraw()
            }
        }

        // the client named a view it should no longer have: it gets everything again
        if (viewNotFound) updateAllViews()
        return requestId != null
    }

    /** What a handshake [request] does to the session, once its connection's key is in place. */
    private fun handshakeTaken(request: Map<String, Any?>) {
        // a new page counts its requests from the start
        if (isNewPage(request)) processedRequestId = -1L
        storageDue = true
        // the new connection is told the address, whatever the one before was told
        lastSentUri = null
        // the list of the live views supersedes the releases, the ones written to the connection before included.
        // A page that is not new holds views: of this session, or of one under its id that the host let go of (a
        // drop, an expiry, a restart) and makes anew now — a release it never heard of; that one gets the list in
        // the answer that starts it, after the views it brings. Only a new page holds none
        releasedViews.clear()
        activeViewsDue = !startDue || !isNewPage(request)
        // a new connection gets every view again: what was sent to the one before may never have arrived (a send
        // to a socket that is going away fails without a word), and a new page has none
        updateAllViews()
    }

    /**
     * The handshake [request] of [connection], whose key the dispatcher agreed ([key], and [serverKey] for the
     * client): the connection is the session's from now on, and the answer carries the host's key and version.
     *
     * The dispatcher calls it holding no lock of its own: a write of the session that fails on a closed socket may be
     * told that close on the writing thread, and the close takes the dispatcher's lock. Once the session's message
     * lock is held, [stillCurrent] says whether [connection] is still the session's: one a newer connection replaced
     * meanwhile puts neither its key nor its socket in place of the newer one's.
     *
     * The answer goes out later, from [HandshakeAnswer.send], so a takeover or a close of the connection does not wait
     * for it. Until then the session's message lock stays held, so nothing else reaches the socket before that answer.
     *
     * @return the answer to send, at once and on the same thread; or why there is none, holding no lock
     */
    internal fun acceptHandshake(
        connection: WebSocketConnection,
        key: RemoteDataSecurity.Agreed,
        request: Map<String, Any?>,
        stillCurrent: () -> Boolean,
    ): HandshakeOutcome {
        messageLock.lock()
        try {
            val refused = when {
                !stillCurrent() -> HandshakeRefused.Superseded
                !attach(connection) -> HandshakeRefused.Claimed
                else -> null
            }
            if (refused != null) {
                messageLock.unlock()
                return refused
            }
            dataSecurity.useKey(key.key)
            protocolAccepted = true
            pendingProtocol = true
            pendingServerKey = key.serverKey
            handshakeTaken(request)
        } catch (e: Throwable) {
            messageLock.unlock()
            throw e
        }
        return HandshakeAnswer(request)
    }

    /** The answer to a handshake [acceptHandshake] took, which holds the session's message lock until it is sent. */
    internal inner class HandshakeAnswer(private val request: Map<String, Any?>) : HandshakeOutcome {
        /** Writes the answer, at once, and lets go of the message lock. */
        @Throws(IOException::class)
        fun send() {
            try {
                respond(request = request, ranEvents = false)
            } catch (e: Exception) {
                throw ResponseNotSent(e)
            } finally {
                messageLock.unlock()
            }
        }
    }

    /**
     * A session made from the first message after the handshake [handshake] of [connection], whose answer the
     * dispatcher already sent with [key]'s host part: the connection is attached, and the session reads the message
     * next ([receive]), with what the client keeps when [bootstrap] — the message is the first after the handshake —
     * and otherwise with it still to come, in the next bootstrap.
     *
     * @return `false` when the session was let go of meanwhile ([claimIfIdle])
     */
    internal fun begin(
        connection: WebSocketConnection,
        key: RemoteDataSecurity.Agreed,
        handshake: Map<String, Any?>,
        bootstrap: Boolean,
    ): Boolean = messageLock.withLock {
        if (!attach(connection)) return false
        dataSecurity.useKey(key.key)
        protocolAccepted = true
        handshakeTaken(handshake)
        if (!bootstrap) storageDue = false
        true
    }

    private fun isNewPage(request: Map<String, Any?>): Boolean = RemoteProtocol.isNewPage(request)

    /** The id an answer to [request] carries: its own — a handshake's may be the new page's `-1` —, or the last one's. */
    private fun answeredIdOf(request: Map<String, Any?>): Long = RemoteProtocol.answeredIdOf(request) ?: lastRequestId

    private fun discarded(what: String, e: ClientInputException) {
        LOG.warn("Session {}: discarded {} ({})", RemoteAppSecurity.logName(id), what, e.message)
    }

    /**
     * Answers [request]. With [ranEvents], even when nothing changed: the client waits for the answer to what its user
     * did (it shows it is busy until then), and drops the request from its queue with it.
     */
    private fun respond(request: Map<String, Any?>, ranEvents: Boolean) =
        writeLock.withLock { inTheTurnIfFree { computed -> respondLocked(request, ranEvents, computed) } }

    /** @return whether no derived field is owed after it, as [flush] */
    private fun respondLocked(request: Map<String, Any?>, ranEvents: Boolean, computed: Boolean): Boolean {
        // up to the last request run: to a handshake, what the client may drop from its queue
        val requestId = maxOf(answeredIdOf(request), processedRequestId)
        lastRequestId = requestId

        // the client went away while its message ran: what changed waits for its next connection
        val ws = wsSession ?: return false

        // a session not started yet (the handshake's answer) says only its key and version: the screen goes with the
        // message that starts it
        if (startDue) {
            send(ws = ws, requestId = requestId, views = emptyList(), screen = false)
            return true
        }

        // a navigation under way (one an action outside this message runs): its screen, half built, waits for the flush
        // after it — the views, the ones it released, the live ones and the address. The answer goes without them
        val navigations = app.navigationsStarted
        val screen = !app.isNavigating
        if (!screen) registry?.enqueueDirty(this)
        if (screen && computed) commitComputedState()
        val views = if (screen) takeDirtyViews() else emptyList()

        // outside a request of the client's, a new address alone waits for the next answer
        val nothingToSay = views.isEmpty() && (!screen || releasedViews.isEmpty() && !activeViewsDue) &&
            pendingServerKey == null && !pendingProtocol && !clientStorage.hasChanges() && !clientFiles.hasRequestsDue()
        val started = creationAnswerDue
        creationAnswerDue = false
        if (!ranEvents && !started && nothingToSay) return screen

        // a navigation that started while the answer was built: the answer goes without the screen
        if (!send(ws = ws, requestId = requestId, views = views, screen = screen, navigations = navigations)) {
            send(ws = ws, requestId = requestId, views = emptyList(), screen = false)
            return false
        }
        return screen
    }

    /**
     * Runs a [write] in a turn of the actions when the turn is free, and then with the presenters' derived fields
     * (`computed`), which are their code and never run beside an action; [write] returns whether none is owed after
     * it. The write does not wait for the turn: when an action holds it (a load's answer, an action the server
     * started), it goes at once without them, and a flush after the action computes them ([computedDue]).
     */
    private inline fun inTheTurnIfFree(crossinline write: (computed: Boolean) -> Boolean) {
        // the write tells whether it computed them: one that wrote no screen (a navigation under way) leaves them owed
        if (app.tryRunAction { if (write(true)) computedDue = false }) return
        computedDue = true
        registry?.enqueueDirty(this)
        write(false)
    }

    /** The presenters' derived fields, in the turn: what they change goes in the write that follows. */
    private fun commitComputedState() {
        try {
            app.commitComputedState()
        } catch (e: Exception) {
            LOG.error("commitComputedState", e)
        }
    }

    private fun takeDirtyViews(): List<RemoteViewImpl<*>> {
        val views = ArrayList<RemoteViewImpl<*>>()
        val iter = dirtyViewMap.entries.iterator()
        while (iter.hasNext()) {
            views.add(iter.next().value)
            iter.remove()
        }
        return views
    }

    private fun answer(
        requestId: Long,
        views: List<RemoteViewImpl<*>>,
        serverKey: String?,
        protocol: Boolean,
        address: String?,
        replace: HistoryReplace?,
        released: MutableList<String>,
        taken: MutableList<RemoteViewImpl<*>>,
        storage: Map<String, Map<String, String?>>?,
        files: List<RemoteClientFiles.Read>,
        activeViews: Boolean,
        screen: Boolean,
    ): String {
        val out = StringWriter()
        val json = JsonExtensibleObjectOutput(JsonWriter(out))
        try {
            json.beginObject()
            json.name("requestId").value(requestId)
            serverKey?.let { json.name("serverKey").value(it) }
            if (protocol) json.name("protocol").value(RemoteProtocol.VERSION.toLong())
            if (storage != null) {
                json.name("storage")
                json.beginObject()
                for ((scope, changes) in storage) {
                    json.name(scope)
                    json.beginObject()
                    for ((key, change) in changes) {
                        json.name(key)
                        val wire = clientStorage.wireValue(change)
                        if (wire == null) json.nullValue() else json.value(wire)
                    }
                    json.endObject()
                }
                json.endObject()
            }
            clientFiles.write(json, files)
            if (address != null) {
                json.name("uri").value(address)
                if (replace != null) {
                    json.name("uriReplace").value(true)
                    val under = replace.placesUnder
                    if (under.isNotEmpty()) {
                        json.name("uriReplaceUnder").beginArray()
                        for (name in under.sorted()) json.value(name)
                        json.endArray()
                    }
                }
            }
            // loads still on their way (the screen's deliveries): more is coming, and then the message that says not.
            // Recorded as written, and put back by [send] when the answer does not go
            if (app.deliveriesPending > 0) {
                json.name("pending").value(true)
                pendingAnnounced = true
                // the last one answered between the count read and the mark: nobody else will ask for the flush
                if (app.deliveriesPending == 0) registry?.enqueueDirty(this)
            } else if (pendingAnnounced) {
                json.name("pending").value(false)
                pendingAnnounced = false
            }
            if (views.isNotEmpty()) {
                json.name("scopes")
                json.beginArray()
                writeScopes(json, views, taken)
                json.endArray()
            }
            // after the scopes that let go of them; not without the screen, whose views the client still shows
            if (screen) while (true) released.add(releasedViews.poll() ?: break)
            if (released.isNotEmpty()) {
                json.name("releasedViews")
                json.beginArray()
                released.forEach { json.value(it) }
                json.endArray()
            }
            // after the scopes too: every view alive once this answer is read
            if (activeViews) {
                json.name("activeViews")
                json.beginArray()
                viewMap.keys.forEach { json.value(it) }
                json.endArray()
            }
            json.endObject()
        } finally {
            json.flush()
        }
        return out.toString()
    }

    /**
     * Writes the scopes of [views] and of every view created while writing them (a scope written for the first time
     * creates the views of the scopes inside it), so the client gets a parent and its children in the same message.
     * The presenters computed their derived fields before the views were taken, in the turn ([inTheTurnIfFree]).
     */
    private fun writeScopes(
        json: ExtensibleObjectOutput,
        views: List<RemoteViewImpl<*>>,
        taken: MutableList<RemoteViewImpl<*>>,
    ) {
        // a derived field may have changed a view already taken for this message: it goes now, as it is, and not
        // again in the next one
        views.forEach { dirtyViewMap.remove(it.instanceId) }
        val written = HashSet<String>()
        var pending = views
        while (pending.isNotEmpty()) {
            for (view in pending) {
                // a view released while an earlier one was written is skipped
                // a view with nothing to patch writes nothing
                if (!view.released && written.add(view.instanceId)) view.writeScope(json)
            }
            pending = dirtyViewMap.values.filter { it.instanceId !in written }
            pending.forEach { dirtyViewMap.remove(it.instanceId) }
            taken.addAll(pending)
        }
    }
}

/**
 * What [RemoteApplicationSupport] throws when an answer could not be written: whatever failed is its cause. It is no
 * failure of the socket by itself ([RemoteDispatcher.isDisconnection] tells it apart by its type, and looks at its cause).
 */
internal class ResponseNotSent(cause: Throwable) : IOException("Sending response", cause)

/** What [RemoteApplicationSupport.acceptHandshake] did with a handshake: its answer, or why it took none. */
internal sealed interface HandshakeOutcome

/** A handshake [RemoteApplicationSupport.acceptHandshake] did not take: nothing changed, and nothing goes out. */
internal enum class HandshakeRefused : HandshakeOutcome {
    /** A newer connection replaced this one first: its own handshake answers the client. */
    Superseded,

    /** The session was let go of meanwhile ([RemoteApplicationSupport.claimIfIdle]): the dispatcher makes it anew. */
    Claimed,
}
