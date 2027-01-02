package dev.thelinuxdev.kitetorrent.service

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import dev.thelinuxdev.kitetorrent.NativeTls
import dev.thelinuxdev.kitetorrent.data.AppSettings
import dev.thelinuxdev.kitetorrent.data.FileExporter
import dev.thelinuxdev.kitetorrent.data.KiteSettings
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.kitetorrent_core.EngineConfig
import uniffi.kitetorrent_core.ErrorKind
import uniffi.kitetorrent_core.KiteEngine
import uniffi.kitetorrent_core.KiteException
import uniffi.kitetorrent_core.TorrentFile
import uniffi.kitetorrent_core.TorrentSnapshot
import uniffi.kitetorrent_core.TorrentState

fun Throwable.userMessage(fallback: String = "Something went wrong"): String =
    (this as? KiteException.Engine)?.detail ?: message ?: fallback

/** Per-torrent status that only the scheduler knows. */
data class QueueInfo(val wanted: Set<String> = emptySet(), val labels: Map<String, String> = emptyMap())

/**
 * Process-wide owner of the engine. Every engine call runs on one serial thread, so commands
 * apply in order and two engines never overlap. The engine stays offline (no sockets) until
 * something should actually transfer and the foreground service is up.
 */
object Transfers {
    private const val PREFS = "kitetorrent_transfers"
    private const val KEY_STATE = "state"
    private const val IDLE_GRACE_MS = 5_000L
    private const val BLOCKED_GRACE_MS = 60_000L

    private val dispatcher = Executors.newSingleThreadExecutor { Thread(it, "kite-engine") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val _snapshots = MutableStateFlow<List<TorrentSnapshot>>(emptyList())
    val snapshots: StateFlow<List<TorrentSnapshot>> = _snapshots.asStateFlow()
    private val _queue = MutableStateFlow(QueueInfo())
    val queue: StateFlow<QueueInfo> = _queue.asStateFlow()
    private val _history = MutableStateFlow<Map<String, List<ULong>>>(emptyMap())
    val speedHistory: StateFlow<Map<String, List<ULong>>> = _history.asStateFlow()
    private val _files = MutableStateFlow<Map<String, List<TorrentFile>>>(emptyMap())
    val fileLists: StateFlow<Map<String, List<TorrentFile>>> = _files.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    @Volatile var uiVisible = false
    @Volatile private var app: Context? = null
    private val ctx: Context get() = app!!
    private val prefs: SharedPreferences get() = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val settings: KiteSettings get() = AppSettings.state.value

    // Everything below is confined to `dispatcher`.
    private var engine: KiteEngine? = null
    private var engineConfig: EngineConfig? = null
    private var boundVpn: Network? = null
    private var pollJob: Job? = null
    private var idleSince = 0L
    private var service: TorrentForegroundService? = null
        set(value) {
            field = value
            serviceRunning = value != null
        }
    private var serviceStartId = 0
    private var loaded = false

    private val wanted = LinkedHashSet<String>()
    private val manualSeed = HashSet<String>()
    private val retry = HashSet<String>()
    private val magnets = HashMap<String, String>()
    private val notes = HashMap<String, String>()
    private val seedMs = HashMap<String, Long>()
    private val seedBytes = HashMap<String, Long>()
    private val lastUploaded = HashMap<String, Long>()
    private val lastProgress = HashMap<String, Pair<ULong, Long>>()
    private val exportAttempted = HashSet<String>()
    private var lastTick = 0L
    private var lastSaved = ""
    private var lastBlock: Block? = null

    fun init(context: Context) {
        if (app != null) return
        synchronized(this) {
            if (app != null) return
            AppSettings.load(context)
            app = context.applicationContext
        }
    }

    fun showMessage(text: String?) {
        _message.value = text
    }

    private fun command(block: suspend () -> Unit) {
        scope.launch {
            try {
                loadState()
                block()
            } catch (t: Throwable) {
                if (t is VirtualMachineError) throw t
                _message.value = t.userMessage()
            }
            saveState()
            ensurePolling()
        }
    }

    // ---- Commands ----

    /** Loads saved transfers and resumes any that were interrupted. Call while the app is visible. */
    fun hydrate(context: Context) {
        init(context)
        command {
            if (engine == null && _snapshots.value.isEmpty() &&
                (File(FileExporter.getStateDir(ctx), "session.json").exists() || magnets.isNotEmpty())
            ) {
                engine(online = false)
                reconcile()
            }
            if (wanted.isNotEmpty()) requestService()
        }
    }

    fun addMagnet(uri: String) = command {
        val id = engine(online = false).addMagnet(uri, false)
        magnets[id] = uri
        want(id)
    }

    fun addTorrent(bytes: ByteArray) = command {
        val id = engine(online = false).addTorrentBytes(bytes)
        magnets.remove(id)
        want(id)
    }

    fun resume(id: String) = command {
        engine(online = false)
        val snap = _snapshots.value.firstOrNull { it.id == id }
        if (snap?.state?.isFinished == true) {
            manualSeed += id
            seedMs.remove(id)
            seedBytes.remove(id)
        }
        want(id)
    }

    fun resumeAll() = command {
        engine(online = false)
        val ids = _snapshots.value.filter { !it.state.isFinished && it.id !in wanted }.map { it.id }
        ids.forEach { markWanted(it) }
        if (ids.isNotEmpty()) announceAndStart()
    }

    fun pause(id: String) = command {
        unwant(id)
        reconcile()
    }

    fun pauseAll() = command {
        wanted.toList().forEach { unwant(it) }
        reconcile()
    }

    internal fun recheck() = command { reconcile() }

    /** Pauses everything and shuts the engine down at once. */
    fun stopAll() = command {
        wanted.toList().forEach { unwant(it) }
        reconcile()
        shutdown()
    }

    fun remove(id: String) = command {
        val eng = engine(online = false)
        FileExporter.forget(ctx, id)
        unwant(id)
        magnets.remove(id)
        seedMs.remove(id)
        seedBytes.remove(id)
        exportAttempted.remove(id)
        _files.update { it - id }
        _history.update { it - id }
        try {
            eng.remove(id, true)
        } finally {
            reconcile()
        }
    }

    /** Saves to Downloads, then removes the app's copy only if the save worked. */
    fun saveAndRemove(id: String) = command {
        val snap = _snapshots.value.firstOrNull { it.id == id } ?: return@command
        val started = startExport(snap) { ok -> if (ok) remove(id) }
        if (!started) _message.value = "Still saving. Try again when it finishes."
    }

    fun export(id: String) = command {
        val snap = _snapshots.value.firstOrNull { it.id == id } ?: return@command
        startExport(snap)
    }

    fun loadFiles(id: String) = command {
        val files = engine(online = false).listFiles(id)
        _files.update { it + (id to files) }
    }

    suspend fun files(id: String): List<TorrentFile> = withContext(dispatcher) {
        runCatching {
            loadState()
            engine(online = false).listFiles(id)
        }.getOrDefault(emptyList()).also { ensurePolling() }
    }

    fun selectFiles(id: String, indices: List<UInt>) = command {
        val eng = engine(online = false)
        if (FileExporter.isExporting(id)) error("Wait for saving to finish before changing files.")
        eng.selectFiles(id, indices)
        val files = eng.listFiles(id)
        _files.update { it + (id to files) }
        val snap = eng.snapshots().firstOrNull { it.id == id }
        if (snap != null && !snap.state.isFinished) {
            FileExporter.forgetSavedMark(ctx, id)
            exportAttempted.remove(id)
            manualSeed.remove(id)
            want(id)
        } else {
            reconcile()
        }
    }

    fun settingsChanged() = command {
        engine?.let { eng ->
            val cfg = engineConfig
            if (cfg != null && !cfg.offline) {
                val next = buildConfig(offline = false)
                if (next.copy(downloadLimitBps = cfg.downloadLimitBps, uploadLimitBps = cfg.uploadLimitBps) != cfg) {
                    closeEngine()
                } else {
                    eng.setRateLimits(next.downloadLimitBps, next.uploadLimitBps)
                }
            }
        }
        reconcile()
        if (wanted.isNotEmpty()) requestService()
    }

    // ---- Service hooks ----

    internal fun attach(svc: TorrentForegroundService, startId: Int) {
        init(svc)
        command {
            service = svc
            serviceStartId = startId
            idleSince = 0L
            if (wanted.isNotEmpty()) {
                // Safety net in case Android kills the process without warning.
                ResumeJobService.schedule(ctx, settings, delayMs = ResumeJobService.WATCHDOG_MS)
                try {
                    engine(online = false)
                } catch (e: Exception) {
                    wanted.toList().forEach { unwant(it) }
                    shutdown()
                    throw e
                }
            }
            reconcile()
        }
    }

    internal fun detach(svc: TorrentForegroundService, keepWanted: Boolean) = command {
        if (service !== svc) return@command
        service = null
        if (!keepWanted) wanted.toList().forEach { unwant(it) }
        shutdown()
    }

    @Volatile internal var serviceRunning = false
        private set

    internal fun hasWanted(context: Context): Boolean {
        init(context)
        val raw = prefs.getString(KEY_STATE, null) ?: return false
        return runCatching { JSONObject(raw).getJSONArray("wanted").length() > 0 }.getOrDefault(false)
    }

    // ---- Internals ----

    private fun markWanted(id: String) {
        wanted += id
        retry += id
        notes.remove(id)
        lastProgress.remove(id)
    }

    private fun want(id: String) {
        markWanted(id)
        announceAndStart()
    }

    private fun unwant(id: String) {
        wanted -= id
        manualSeed -= id
        retry -= id
        notes.remove(id)
        lastProgress.remove(id)
    }

    private fun announceAndStart() {
        TransferPolicy.check(ctx, settings)?.let { _message.value = it.message }
        saveState()
        reconcile()
        requestService()
    }

    private fun requestService() {
        if (service != null) return
        if (TransferPolicy.check(ctx, settings) != null) {
            ResumeJobService.schedule(ctx, settings)
            return
        }
        if (!startService()) Notifications.tapToResume(ctx, "Downloads paused", "Tap to resume your downloads.")
    }

    /** Android may refuse to start a foreground service from the background. */
    internal fun startService(context: Context = ctx): Boolean = try {
        context.startForegroundService(Intent(context, TorrentForegroundService::class.java))
        true
    } catch (e: RuntimeException) {
        false
    }

    private fun buildConfig(offline: Boolean): EngineConfig {
        val s = settings
        return EngineConfig(
            downloadDir = FileExporter.getDownloadDir(ctx).absolutePath,
            stateDir = FileExporter.getStateDir(ctx).absolutePath,
            offline = offline,
            enableDht = s.enableDht,
            enableExtraTrackers = s.extraTrackers,
            enableLsd = s.enableLsd,
            enableUpnp = s.enableUpnp,
            transportMode = s.transport.coreMode,
            encryptionMode = s.encryption.coreMode,
            ipv4Only = s.ipv4Only,
            peerLimit = s.peerLimit.toUInt(),
            downloadLimitBps = s.downloadLimitBps,
            uploadLimitBps = s.uploadLimitBps,
            proxyUrl = s.proxyUrl.trim().ifEmpty { null }
        )
    }

    /** Returns the running engine, upgrading an offline one when [online] is needed. */
    private fun engine(online: Boolean): KiteEngine {
        engine?.let { if (!online || engineConfig?.offline == false) return it }
        val config = buildConfig(offline = !online)
        closeEngine()
        if (online) {
            if (!NativeTls.ensureInitialized(ctx)) {
                _message.value = "Secure connections are unavailable, so HTTPS trackers are skipped."
            }
            if (settings.requireVpn) {
                // Pin every socket of this process to the VPN so nothing leaks if it drops.
                val vpn = TransferPolicy.vpnNetwork(ctx) ?: error(Block.VPN.message)
                val cm = ctx.getSystemService(ConnectivityManager::class.java)
                check(cm.bindProcessToNetwork(vpn)) { "Could not bind to the VPN." }
                boundVpn = vpn
            }
        }
        val eng = try {
            KiteEngine(config)
        } catch (t: Throwable) {
            unbindVpn()
            throw t
        }
        engine = eng
        engineConfig = config
        eng.startupWarning()?.let { _message.value = it }
        for ((id, uri) in magnets.toList()) {
            try {
                eng.addMagnet(uri, false)
            } catch (e: KiteException.Engine) {
                if (e.kind == ErrorKind.ALREADY_EXISTS || e.kind == ErrorKind.INVALID_INPUT) magnets.remove(id)
            }
        }
        _snapshots.value = mergeKnown(eng.snapshots())
        return eng
    }

    private fun unbindVpn() {
        if (boundVpn != null) {
            ctx.getSystemService(ConnectivityManager::class.java)?.bindProcessToNetwork(null)
            boundVpn = null
        }
    }

    private fun closeEngine() {
        val eng = engine ?: return
        _snapshots.value = mergeKnown(eng.snapshots()).map { it.stopped() }
        engine = null
        engineConfig = null
        lastUploaded.clear()
        lastProgress.clear()
        runCatching { eng.shutdown() }
        eng.close()
        unbindVpn()
    }

    private fun shutdown() {
        closeEngine()
        _history.value = emptyMap()
        pollJob?.cancel()
        pollJob = null
        idleSince = 0L
        publishQueue(emptySet(), TransferPolicy.check(ctx, settings))
        service?.finish(serviceStartId)
        service = null
        if (wanted.isNotEmpty()) ResumeJobService.schedule(ctx, settings) else ResumeJobService.cancel(ctx)
    }

    private fun TorrentSnapshot.stopped(): TorrentSnapshot = copy(
        state = when {
            state is TorrentState.Seeding -> TorrentState.Completed
            state.isActive -> TorrentState.Paused
            else -> state
        },
        checking = false,
        downloadBps = 0uL,
        uploadBps = 0uL,
        connectedPeers = 0u,
        dhtNodes = 0u
    )

    /** Keeps the last known progress while a fresh engine re-checks files. */
    private fun mergeKnown(list: List<TorrentSnapshot>): List<TorrentSnapshot> {
        if (list.none { it.checking }) return list
        val known = _snapshots.value.associateBy { it.id }
        return list.map { s ->
            val old = known[s.id]
            if (!s.checking || s.state is TorrentState.Initializing || old == null) s
            else s.copy(
                state = if (old.state.isFinished) TorrentState.Completed else s.state,
                downloadedBytes = old.downloadedBytes,
                totalBytes = old.totalBytes
            )
        }
    }

    private fun startExport(snap: TorrentSnapshot, onDone: (Boolean) -> Unit = {}): Boolean {
        val files = engine(online = false).listFiles(snap.id)
        val started = FileExporter.startExport(ctx, snap.id, snap.name, files) { result ->
            result.exceptionOrNull()?.let {
                Notifications.event(ctx, snap.id.hashCode(), "Couldn't save ${snap.name}", it.userMessage())
            }
            onDone(result.isSuccess)
        }
        if (started && service == null) startService()
        return started
    }

    private fun publishQueue(queued: Set<String>, block: Block?) {
        val labels = HashMap(notes)
        for (id in wanted) {
            when {
                block != null -> labels[id] = block.label
                id in queued -> labels[id] = "Queued"
                service == null -> labels[id] = "Waiting to resume"
            }
        }
        _queue.value = QueueInfo(wanted.toSet(), labels)
    }

    /** Brings the engine in line with what the user wants and what policy allows. */
    private fun reconcile() {
        val s = settings
        val block = TransferPolicy.check(ctx, s)
        if (block != null && block != lastBlock && service != null && engineConfig?.offline == false) {
            _message.value = block.message
        }
        lastBlock?.let { old -> if (old != block) _message.compareAndSet(old.message, null) }
        lastBlock = block

        if (engineConfig?.offline == false && (block != null ||
                (s.requireVpn && boundVpn != TransferPolicy.vpnNetwork(ctx)))
        ) {
            closeEngine()
        }
        val canRun = block == null && service != null
        if (canRun && wanted.isNotEmpty() && engineConfig?.offline != false) {
            try {
                engine(online = true)
            } catch (e: Exception) {
                _message.value = e.userMessage("Engine failed to start")
                wanted.toList().forEach { unwant(it) }
                shutdown()
                return
            }
        }

        val eng = engine
        if (eng == null) {
            publishQueue(emptySet(), block)
            return
        }
        var list = mergeKnown(eng.snapshots())
        val now = SystemClock.elapsedRealtime()
        val elapsed = if (lastTick == 0L) 0L else (now - lastTick).coerceIn(0L, 10_000L)
        lastTick = now

        val byId = list.associateBy { it.id }
        magnets.keys.retainAll { byId[it]?.pendingMagnet != null }
        wanted.retainAll { it in byId }

        for (snap in list) {
            val id = snap.id
            if (id !in wanted || snap.checking) continue
            when {
                snap.state is TorrentState.Error -> if (id !in retry) {
                    unwant(id)
                    Notifications.event(ctx, id.hashCode(), "Download failed: ${snap.name}", snap.diagnosticHint ?: "Open KiteTorrent to retry.")
                }
                snap.state.isFinished -> onFinished(snap, s, elapsed)
                snap.state is TorrentState.Downloading -> {
                    val prev = lastProgress[id]
                    if (prev == null || prev.first != snap.downloadedBytes) {
                        lastProgress[id] = snap.downloadedBytes to now
                    } else if (now - prev.second > Scheduler.STALL_TIMEOUT_MS) {
                        unwant(id)
                        notes[id] = "Paused · no progress for 30 min"
                    }
                }
            }
        }

        val plannable = if (retry.isEmpty()) list else list.map {
            if (it.id in retry && it.state is TorrentState.Error) it.copy(state = TorrentState.Paused) else it
        }
        val plan = Scheduler.plan(wanted.toList(), plannable, s.maxConcurrentDownloads, blocked = !canRun)
        var changed = false
        for (snap in list) {
            val id = snap.id
            try {
                if (id in plan.run) {
                    retry -= id
                    if (!snap.state.isActive) {
                        eng.resume(id)
                        changed = true
                    }
                } else if (snap.state.isActive) {
                    eng.pause(id)
                    lastProgress.remove(id)
                    changed = true
                }
            } catch (e: KiteException) {
                if (id in plan.run) {
                    unwant(id)
                    _message.value = e.userMessage()
                }
            }
        }
        if (changed) list = mergeKnown(eng.snapshots())
        _snapshots.value = list
        publishQueue(plan.queued, block)
    }

    private fun onFinished(snap: TorrentSnapshot, s: KiteSettings, elapsed: Long) {
        val id = snap.id
        val manual = id in manualSeed
        if (!manual && snap.state is TorrentState.Seeding && id !in seedMs) {
            Notifications.event(ctx, id.hashCode(), "Download complete", snap.name)
            if (id in _files.value) {
                engine?.let { e -> runCatching { e.listFiles(id) }.onSuccess { f -> _files.update { it + (id to f) } } }
            }
        }
        if (!manual && s.autoSaveOnComplete && !FileExporter.hasAutoSaved(ctx, id) && exportAttempted.add(id)) {
            runCatching { startExport(snap) }
        }
        if (!manual && s.stopSeedingOnComplete) {
            unwant(id)
            return
        }
        val uploaded = snap.uploadedBytes.toLong()
        val delta = (uploaded - (lastUploaded[id] ?: 0L)).coerceAtLeast(0L)
        lastUploaded[id] = uploaded
        val bytes = (seedBytes[id] ?: 0L) + delta
        val ms = (seedMs[id] ?: 0L) + if (snap.state is TorrentState.Seeding) elapsed else 0L
        seedBytes[id] = bytes
        seedMs[id] = ms
        if (Scheduler.seedLimitReached(bytes, snap.totalBytes.toLong(), ms)) {
            unwant(id)
            seedMs.remove(id)
            seedBytes.remove(id)
        }
    }

    private fun recordHistory() {
        val prev = _history.value
        _history.value = _snapshots.value.associate { s ->
            s.id to ((prev[s.id] ?: emptyList()) + s.downloadBps).takeLast(36)
        }.filterValues { h -> h.any { it > 0uL } }
    }

    private fun ensurePolling() {
        if (pollJob?.isActive == true || (engine == null && service == null)) return
        pollJob = scope.launch {
            while (isActive) {
                delay(if (uiVisible) 1000L else 3000L)
                runCatching { reconcile() }.onFailure { _message.value = it.userMessage() }
                recordHistory()
                saveState()

                val list = _snapshots.value
                val busy = list.any { it.state.isActive || it.checking } || FileExporter.hasActiveExports
                val now = SystemClock.elapsedRealtime()
                service?.update(list, busy)
                if (busy) {
                    idleSince = 0L
                    continue
                }
                if (idleSince == 0L) idleSince = now
                val grace = if (wanted.isNotEmpty() && service != null) BLOCKED_GRACE_MS else IDLE_GRACE_MS
                if (now - idleSince >= grace) {
                    // Nothing is blocking and nothing runs: give up so the resume job can't loop.
                    if (service != null && lastBlock == null) wanted.toList().forEach { unwant(it) }
                    saveState()
                    shutdown()
                    return@launch
                }
            }
        }
    }

    // ---- Persistence ----

    private fun loadState() {
        if (loaded) return
        loaded = true
        val raw = prefs.getString(KEY_STATE, null)
        if (raw == null) {
            migrateLegacy()
            return
        }
        runCatching {
            val o = JSONObject(raw)
            o.optJSONArray("wanted")?.let { a -> for (i in 0 until a.length()) wanted += a.getString(i) }
            o.optJSONArray("seed")?.let { a -> for (i in 0 until a.length()) manualSeed += a.getString(i) }
            o.optJSONObject("magnets")?.let { m -> m.keys().forEach { magnets[it] = m.getString(it) } }
            o.optJSONObject("seedMs")?.let { m -> m.keys().forEach { seedMs[it] = m.getLong(it) } }
            o.optJSONObject("seedBytes")?.let { m -> m.keys().forEach { seedBytes[it] = m.getLong(it) } }
        }
        lastSaved = raw
    }

    /** In earlier versions the engine's own session file recorded what was running. */
    private fun migrateLegacy() {
        runCatching {
            val torrents = JSONObject(File(FileExporter.getStateDir(ctx), "session.json").readText())
                .getJSONObject("torrents")
            torrents.keys().asSequence().sortedBy { it.toIntOrNull() ?: 0 }.forEach { k ->
                val t = torrents.getJSONObject(k)
                if (!t.optBoolean("is_paused", true)) wanted += t.getString("info_hash")
            }
        }
        saveState()
    }

    private fun saveState() {
        if (!loaded) return
        val json = JSONObject()
            .put("wanted", JSONArray(wanted.toList()))
            .put("seed", JSONArray(manualSeed.toList()))
            .put("magnets", JSONObject(magnets as Map<*, *>))
            // Rounded so seeding doesn't rewrite preferences every second.
            .put("seedMs", JSONObject(seedMs.filterKeys { it in wanted }.mapValues { it.value / 60_000 * 60_000 }))
            .put("seedBytes", JSONObject(seedBytes.filterKeys { it in wanted }.mapValues { it.value shr 24 shl 24 }))
            .toString()
        if (json != lastSaved) {
            prefs.edit().putString(KEY_STATE, json).apply()
            lastSaved = json
        }
    }
}
