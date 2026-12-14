package com.opennote.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.LinkProperties
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.io.*
import java.net.*
import java.security.SecureRandom
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Authenticated, encrypted, foreground-only peer connections on Wi-Fi. Drive remains the backup. */
@Suppress("DEPRECATION")
internal class LocalNetworkSync(
    context: Context,private val credentials: LocalSyncCredentials,private val deviceId: String,
    private val initialBase: NotebookLibrary,initial: NotebookLibrary,
    private val onPatch: (LocalSyncPatch,(Boolean)->Unit)->Unit,
    private val onPeers: (Int)->Unit,private val onError: (String)->Unit,
    private val onAcknowledged: (NotebookLibrary, Long) -> Unit = { _, _ -> },
    private val wifiAvailable: (() -> Boolean)? = null,
    private val onTransferStatus: (String?) -> Unit = {}
) : AutoCloseable {
    private val nsd=context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val connectivity=context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val mediaDisk = LocalMediaDisk(File(context.cacheDir, "wifi-media/${credentials.group}"))
    private val running=AtomicBoolean(true)
    private val latest=AtomicReference(initial)
    private val peers=ConcurrentHashMap<String,Peer>()
    private val found=ConcurrentHashMap<String,NsdServiceInfo>()
    private val connecting=ConcurrentHashMap.newKeySet<String>()
    private val resolving=AtomicBoolean(false)
    private val slots=Semaphore(4)
    private val io=Executors.newCachedThreadPool { Thread(it,"opennote-local-io").apply { isDaemon=true } }
    private val writer=Executors.newScheduledThreadPool(2) { Thread(it,"opennote-local-send").apply { isDaemon=true } }
    @Volatile private var server: ServerSocket?=null
    @Volatile private var advertised=false
    @Volatile private var discovering=false
    private val prefix="OpenNote-${credentials.group}-"
    private val serviceName=prefix+deviceId
    private var monitoringWifi = false
    private val reportedNetworkChange = AtomicBoolean(false)
    private val wifiAddresses = ConcurrentHashMap<Network, List<android.net.LinkAddress>>()
    @Volatile private var startedOn: Network? = null
    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
            val previous = wifiAddresses.put(network, properties.linkAddresses)
            if (network == startedOn && previous != null && previous.toSet() != properties.linkAddresses.toSet())
                restartForNetworkChange()
        }
        override fun onLost(network: Network) {
            wifiAddresses.remove(network)
            if (network == startedOn) restartForNetworkChange()
        }
    }

    private fun restartForNetworkChange() {
        if (running.get() && reportedNetworkChange.compareAndSet(false, true))
            onError("Wi-Fi changed. Reconnecting live sync…")
    }

    init { require(deviceId.matches(Regex("[0-9a-f]{32}"))) }
    fun start() {
        if (wifiAvailable == null) monitoringWifi = runCatching {
            connectivity.registerNetworkCallback(NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifiCallback)
        }.isSuccess
        io.execute {
            try {
                require(onWifi()) { WIFI_REQUIRED }
                mediaDisk.trim()
                if (wifiAvailable == null) startedOn = connectivity.activeNetwork
                val socket=ServerSocket(0,8).also { server=it }
                if (!running.get()) { socket.close();return@execute }
                nsd.registerService(NsdServiceInfo().apply { serviceName=this@LocalNetworkSync.serviceName;serviceType=TYPE;port=socket.localPort },
                    NsdManager.PROTOCOL_DNS_SD,registration)
                nsd.discoverServices(TYPE,NsdManager.PROTOCOL_DNS_SD,discovery)
                writer.scheduleWithFixedDelay({
                    if (running.get() && !onWifi()) onError(WIFI_REQUIRED)
                    else if (running.get() && wifiAvailable == null && connectivity.activeNetwork != startedOn)
                        restartForNetworkChange()
                    else if (running.get()) {
                        resolveNext()
                        peers.values.forEach { it.ping() }
                    }
                },1,3,TimeUnit.SECONDS)
                while (running.get()) {
                    val accepted=socket.accept()
                    if (!localAddress(accepted.inetAddress) || !slots.tryAcquire()) accepted.close()
                    else io.execute { authenticate(accepted,null) }
                }
            } catch (error: Exception) {
                if (running.get()) onError(error.message ?: "Local Wi-Fi connection unavailable")
            }
        }
    }
    fun update(library: NotebookLibrary) {
        latest.set(library)
        peers.values.forEach { it.requestSend() }
    }
    private fun reportTransferStatus() {
        onTransferStatus(peers.values.firstNotNullOfOrNull { it.transferStatus })
    }
    private fun onWifi(): Boolean = wifiAvailable?.invoke() ?: (connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
    private fun peerId(name: String): String? = name.removePrefix(prefix).substringBefore(" (").takeIf {
        name.startsWith(prefix) && it.matches(Regex("[0-9a-f]{32}")) && it!=deviceId
    }
    private val registration=object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) { advertised=true;if (!running.get()) runCatching { nsd.unregisterService(this) } }
        override fun onRegistrationFailed(info: NsdServiceInfo,code: Int) { if(running.get()) onError("Local discovery registration failed ($code)") }
        override fun onServiceUnregistered(info: NsdServiceInfo) { advertised=false }
        override fun onUnregistrationFailed(info: NsdServiceInfo,code: Int) { advertised=false }
    }
    private val discovery=object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) { discovering=true;if(!running.get()) runCatching { nsd.stopServiceDiscovery(this) } }
        override fun onServiceFound(info: NsdServiceInfo) {
            val peer=peerId(info.serviceName) ?: return
            // One deterministic connection per pair; the other device accepts it.
            if (deviceId<peer) { found[peer]=info;resolveNext() }
        }
        override fun onServiceLost(info: NsdServiceInfo) { peerId(info.serviceName)?.let { id ->
            found.computeIfPresent(id) { _,current -> if(current.serviceName==info.serviceName) null else current }
        } }
        override fun onDiscoveryStopped(type: String) { discovering=false }
        override fun onStartDiscoveryFailed(type: String,code: Int) { if(running.get()) onError("Local discovery unavailable ($code)") }
        override fun onStopDiscoveryFailed(type: String,code: Int) { discovering=false }
    }
    private fun resolveNext() {
        if (!running.get() || !resolving.compareAndSet(false,true)) return
        val candidate=found.entries.firstOrNull { !peers.containsKey(it.key) && it.key !in connecting }
        if (candidate==null) { resolving.set(false);return }
        connecting+=candidate.key
        try { nsd.resolveService(candidate.value,object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo,code: Int) { connecting-=candidate.key;resolving.set(false) }
            override fun onServiceResolved(info: NsdServiceInfo) {
                resolving.set(false)
                if (!running.get() || !slots.tryAcquire()) { connecting-=candidate.key;return }
                io.execute {
                    var socket: Socket?=null
                    try {
                        val host=info.host ?: throw IOException("No local address")
                        require(localAddress(host))
                        socket=Socket()
                        socket.connect(InetSocketAddress(host,info.port),2500)
                        authenticate(socket,candidate.key)
                    } catch (_: Exception) { runCatching { socket?.close() };slots.release() }
                    finally { connecting-=candidate.key }
                }
            }
        }) } catch (_: Exception) { connecting-=candidate.key;resolving.set(false) }
    }
    private fun authenticate(socket: Socket,expected: String?) {
        var retained=false
        try {
            socket.soTimeout=3000;socket.tcpNoDelay=true
            val input=DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output=DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            val nonce=ByteArray(32).also(SecureRandom()::nextBytes)
            val cipher=LocalSyncCipher(credentials)
            val hello=ByteArrayOutputStream().also { DataOutputStream(it).apply { writeByte(HELLO);writeUTF(deviceId);write(nonce) } }.toByteArray()
            writeFrame(output,cipher.encrypt(hello))
            val reply=DataInputStream(cipher.decrypt(readFrame(input,4096)).inputStream())
            require(reply.readUnsignedByte()==HELLO)
            val id=reply.readUTF();require(id.matches(Regex("[0-9a-f]{32}")) && id!=deviceId && (expected==null || expected==id))
            val peerNonce=ByteArray(32).also(reply::readFully);require(reply.read()==-1)
            val session=localSessionCredentials(credentials,deviceId,nonce,id,peerNonce)
            val peer=Peer(id,socket,input,output,LocalSyncCipher(session,deviceId,id))
            if (!running.get() || peers.putIfAbsent(id,peer)!=null) return
            retained=true;socket.soTimeout=15000
            peer.begin()
            peer.readLoop()
        } catch (_: Exception) { /* Unknown accounts, stale sessions and malformed frames receive no note data. */ }
        finally { if (!retained) { runCatching { socket.close() };slots.release() } }
    }
    private inner class Peer(val id: String,val socket: Socket,val input: DataInputStream,val output: DataOutputStream,val cipher: LocalSyncCipher) {
        private val closed=AtomicBoolean(false)
        private val queued=AtomicBoolean(false)
        private val legacyMedia = LocalSyncMedia()
        private val outboundPages = LocalPageIndex()
        private val installedPages = LocalPageIndex()
        @Volatile private var pullSupported = false
        @Volatile private var pdfSupported = false
        private var incoming: Pair<Long, LocalPullReceive>? = null
        private var receivedMessage = 0L
        private var offer: Pair<Long, LocalPullOffer>? = null
        @Volatile var ready=false
            private set
        @Volatile private var inventoryReceived=false
        @Volatile private var inventorySent = false
        private val state=Any()
        private var base=initialBase
        private var previousSent: NotebookLibrary? = null
        private var inFlight: Pair<Long,NotebookLibrary>?=null
        private var message=0L
        private var initial=true
        private var sentSequence=0L
        private var receivedSequence=0L
        private var awaitingSince=0L
        @Volatile private var lastSent=System.nanoTime()
        @Volatile private var sendingStatus: String? = null
        @Volatile private var receivingStatus: String? = null
        private var sentAssetBytes = 0L
        private var receivedAssetBytes = 0L
        val transferStatus: String? get() = receivingStatus ?: sendingStatus
        private fun fail(error: Throwable) {
            if (closed.get() || !running.get()) return
            android.util.Log.w("OpenNoteSync", "Authenticated Wi-Fi transfer failed", error)
            close()
            onError(localSyncFailureStatus(error))
        }
        fun begin() {
            writer.execute { runCatching {
                send(INVENTORY) {
                    val capabilities = legacyMedia.inventory() + LOCAL_PULL_CAPABILITY + PDF_PULL_CAPABILITY + PDF_SHARED_CAPABILITY
                    writeInt(capabilities.size)
                    capabilities.forEach(::writeUTF)
                }
                inventorySent = true
                requestSend()
            }.onFailure(::fail) }
        }
        fun requestSend() {
            if (!closed.get() && running.get() && queued.compareAndSet(false,true)) runCatching {
                // Hashing/encoding a large library must not occupy the heartbeat scheduler.
                writer.schedule({
                    runCatching { io.execute { queued.set(false);sendLatest() } }.onFailure(::fail)
                },60,TimeUnit.MILLISECONDS)
            }.onFailure(::fail)
        }
        private fun sendLatest() {
            if (closed.get() || !running.get() || !inventorySent || !inventoryReceived) return
            try {
                val snapshot=latest.get()
                val pending=synchronized(state) {
                    if (inFlight!=null || !initial && snapshot.sameCloudContent(base)) return
                    initial=false;val item=(++message) to snapshot
                    inFlight=item;awaitingSince=System.nanoTime();item to base
                }
                synchronized(state) { sendingStatus = "Preparing Wi-Fi changes…";sentAssetBytes = 0L }
                reportTransferStatus()
                val patch = LocalSyncPatch.between(pending.second, snapshot)
                require(pdfSupported || PdfDocuments.sources(patch.base).isEmpty() && PdfDocuments.sources(patch.next).isEmpty()) {
                    "Update OpenNote on the other device to sync original PDF documents."
                }
                val serial = pending.first.first
                if (pullSupported) {
                    val prepared = LocalPullOffer(patch, outboundPages)
                    synchronized(state) { offer = serial to prepared }
                    send(MANIFEST) { writeLong(serial); write(prepared.manifest.encode()) }
                } else {
                    val encoded = legacyMedia.encode(patch)
                    send(DATA) { writeLong(serial); write(encoded) }
                }
            } catch (error: Exception) { fail(error) }
        }
        fun ping() { if (!closed.get() && System.nanoTime()-lastSent>4_000_000_000L) runCatching { writer.execute { runCatching { send(PING) {} }.onFailure { close() } } } }
        private fun send(type: Int,body: DataOutputStream.()->Unit) {
            synchronized(output) {
                if (closed.get()) throw IOException("Closed local connection")
                val plain=ByteArrayOutputStream().also { DataOutputStream(it).apply { writeLong(++sentSequence);writeByte(type);body() } }.toByteArray()
                writeFrame(output,cipher.encrypt(plain));lastSent=System.nanoTime()
            }
        }

        private fun applyPatch(serial: Long, patch: LocalSyncPatch) {
            receivingStatus = "Saving Wi-Fi changes…";reportTransferStatus()
            val sent = synchronized(state) {
                listOfNotNull(previousSent, base.takeIf { ready }, inFlight?.second)
            }
            onPatch(patch.withoutEchoes(sent)) { success ->
                if (!success) close() else writeAsync {
                    send(ACK) { writeLong(serial) }
                    receivingStatus = null;reportTransferStatus()
                }
            }
        }

        private fun writeAsync(action: () -> Unit) {
            runCatching { io.execute { runCatching(action).onFailure(::fail) } }.onFailure(::fail)
        }

        private fun requestNext(serial: Long, transfer: LocalPullReceive) {
            val next = transfer.next()
            if (next == null) {
                val patch = transfer.patch()
                incoming = null
                applyPatch(serial, patch)
            } else writeAsync {
                send(PULL) { writeLong(serial); writeBoolean(next.media); writeUTF(next.hash) }
            }
        }
        fun readLoop() {
            try { while (running.get() && !closed.get()) {
                val plain=DataInputStream(cipher.decrypt(readFrame(input,LOCAL_SYNC_MAX_FRAME+28)).inputStream())
                require(plain.readLong()==++receivedSequence)
                when (plain.readUnsignedByte()) {
                    INVENTORY -> {
                        require(!inventoryReceived)
                        val count=plain.readInt();require(count in 0..LOCAL_SYNC_MAX_MEDIA_ENTRIES)
                        val hashes=List(count) { plain.readUTF() };require(plain.read()==-1)
                        pullSupported = LOCAL_PULL_CAPABILITY in hashes
                        pdfSupported = PDF_PULL_CAPABILITY in hashes && PDF_SHARED_CAPABILITY in hashes
                        legacyMedia.acceptInventory(hashes)
                        inventoryReceived=true;requestSend()
                    }
                    DATA -> {
                        require(inventoryReceived && !pullSupported)
                        val serial=plain.readLong()
                        require(serial == ++receivedMessage)
                        applyPatch(serial, legacyMedia.decode(plain.localReadBounded(LOCAL_SYNC_MAX_FRAME)))
                    }
                    MANIFEST -> {
                        require(pullSupported && incoming == null)
                        receivedAssetBytes = 0L
                        receivingStatus = "Receiving Wi-Fi changes…";reportTransferStatus()
                        val serial = plain.readLong()
                        require(serial == ++receivedMessage)
                        val manifest = LocalPullManifest.decode(plain.localReadBounded(LOCAL_SYNC_MAX_FRAME))
                        val current = latest.get()
                        val known = installedPages.scan(listOf(initialBase, current), manifest.books)
                        val transfer = LocalPullReceive(manifest, known, mediaDisk) { installedPages.findMedia(current, it) }
                        incoming = serial to transfer
                        requestNext(serial, transfer)
                    }
                    PULL -> {
                        require(pullSupported)
                        val serial = plain.readLong()
                        val media = plain.readBoolean()
                        val hash = plain.readUTF().requireLocalHash()
                        require(plain.read() == -1)
                        val current = synchronized(state) { requireNotNull(offer).also { require(it.first == serial) }.second }
                        writeAsync {
                            val bytes = if (media) current.media(hash) else current.page(hash)
                            send(ASSET) { writeLong(serial); writeBoolean(media); writeUTF(hash); write(bytes) }
                            synchronized(state) {
                                if (inFlight?.first == serial) {
                                    sentAssetBytes += bytes.size
                                    sendingStatus = localSyncTransferStatus(receiving = false, sentAssetBytes)
                                }
                            }
                            reportTransferStatus()
                        }
                    }
                    ASSET -> {
                        require(pullSupported)
                        val (serial, transfer) = requireNotNull(incoming)
                        require(plain.readLong() == serial)
                        val media = plain.readBoolean()
                        val hash = plain.readUTF().requireLocalHash()
                        val bytes = plain.localReadBounded(if (media) LOCAL_MEDIA_MAX else LOCAL_SYNC_MAX_FRAME)
                        transfer.receive(LocalPullReceive.Request(hash, media), bytes)
                        receivedAssetBytes += bytes.size
                        receivingStatus = localSyncTransferStatus(receiving = true, receivedAssetBytes);reportTransferStatus()
                        requestNext(serial, transfer)
                    }
                    ACK -> {
                        val serial=plain.readLong();require(plain.read()==-1)
                        val (snapshot, millis) = synchronized(state) {
                            val item=requireNotNull(inFlight)
                            require(item.first==serial)
                            if (ready) previousSent = base
                            base=item.second
                            inFlight=null
                            offer=null
                            sendingStatus = null
                            item.second to (System.nanoTime()-awaitingSince)/1_000_000
                        }
                        if (!ready) { ready=true;onPeers(peers.values.count { it.ready }) }
                        reportTransferStatus()
                        onAcknowledged(snapshot, millis)
                        requestSend()
                    }
                    PING -> require(plain.read()==-1)
                    else -> throw IOException("Unknown local message")
                }
            } } catch (error: Exception) { fail(error) } finally { close() }
        }
        fun close() {
            if (closed.compareAndSet(false,true)) {
                runCatching { socket.close() };peers.remove(id,this);slots.release();if(running.get()) onPeers(peers.values.count { it.ready })
                reportTransferStatus()
            }
        }
    }
    override fun close() {
        if (!running.compareAndSet(true,false)) return
        if (monitoringWifi) runCatching { connectivity.unregisterNetworkCallback(wifiCallback) }
        if (discovering) runCatching { nsd.stopServiceDiscovery(discovery) }
        if (advertised) runCatching { nsd.unregisterService(registration) }
        runCatching { server?.close() };peers.values.toList().forEach { it.close() }
        io.shutdownNow();writer.shutdownNow();onPeers(0)
    }
    companion object {
        private const val WIFI_REQUIRED = "Connect both tablets to the same Wi-Fi"
        private const val TYPE="_opennote._tcp."
        private const val HELLO=1;private const val DATA=2;private const val ACK=3;private const val PING=4;private const val INVENTORY=5
        private const val MANIFEST = 6
        private const val PULL = 7
        private const val ASSET = 8
        private fun localAddress(address: InetAddress): Boolean = address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress ||
            (address is Inet6Address && address.address[0].toInt() and 0xFE == 0xFC)
        private fun writeFrame(output: DataOutputStream,frame: ByteArray) { require(frame.size<=LOCAL_SYNC_MAX_FRAME+28);output.writeInt(frame.size);output.write(frame);output.flush() }
        private fun readFrame(input: DataInputStream,limit: Int): ByteArray {
            val size=input.readInt();require(size in 28..limit)
            return ByteArray(size).also(input::readFully)
        }
    }
}
