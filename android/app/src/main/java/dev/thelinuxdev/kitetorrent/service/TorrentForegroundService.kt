package dev.thelinuxdev.kitetorrent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.thelinuxdev.kitetorrent.MainActivity
import dev.thelinuxdev.kitetorrent.NativeTls
import dev.thelinuxdev.kitetorrent.data.AppSettings
import dev.thelinuxdev.kitetorrent.data.FileExporter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.kitetorrent_core.EngineConfig
import uniffi.kitetorrent_core.KiteEngine
import uniffi.kitetorrent_core.TorrentFile
import uniffi.kitetorrent_core.TorrentSnapshot
import uniffi.kitetorrent_core.TorrentState

/**
 * Battery-safe foreground service (type: dataSync).
 * - Thread-safe engine lifecycle via Mutex (never races or leaks dual Tokio runtimes).
 * - Pause All / Resume All / Stop Seeding / Stop Engine / List Files controls.
 * - Notification action buttons (Pause all, Stop).
 * - Optional Wi-Fi-only metered-network auto-pause and auto-save on complete.
 * - Handles Android 15's 6-hour dataSync cap via onTimeout() off the Main Thread.
 */
class TorrentForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engineMutex = Mutex()
    private val engineRef = AtomicReference<KiteEngine?>(null)
    private var pollJob: Job? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var batteryReceiver: BroadcastReceiver? = null
    private var lastNotificationText: String? = null
    private var lastNotificationAtMs: Long = 0L
    private val pendingCommands = AtomicInteger(0)
    private val latestStartId = AtomicInteger(0)
    private val autoSavedAttemptedIds = ConcurrentHashMap.newKeySet<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppSettings.load(this)
        NativeTls.ensureInitialized(applicationContext)
        createNotificationChannel()
        registerNetworkCallback()
        registerBatteryReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId.set(startId)
        // Every startForegroundService() caller on Android 8-16 MUST enter foreground promptly
        // to avoid ForegroundServiceDidNotStartInTimeException.
        when (intent?.action) {
            ACTION_ADD_MAGNET -> {
                val uri = intent.getStringExtra(EXTRA_MAGNET_URI)?.trim()
                if (uri.isNullOrEmpty()) {
                    _lastError.value = "Empty magnet link"
                    startForegroundCompat(buildNotification("Ready"))
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                startForegroundCompat(buildNotification("Starting KiteTorrent…"))
                pendingCommands.incrementAndGet()
                scope.launch {
                    try {
                        engineMutex.withLock {
                            runCatching {
                                ensureEngineUnlocked().addMagnet(uri, null)
                                syncSnapshotsOnce()
                            }.onFailure { err ->
                                _lastError.value = err.message ?: "Failed to add magnet link"
                            }
                        }
                        startPolling()
                    } finally {
                        pendingCommands.decrementAndGet()
                    }
                }
            }

            ACTION_ADD_TORRENT_BYTES -> {
                val bytes = intent.getByteArrayExtra(EXTRA_TORRENT_BYTES)
                if (bytes == null || bytes.isEmpty()) {
                    _lastError.value = "Empty .torrent file"
                    startForegroundCompat(buildNotification("Ready"))
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                startForegroundCompat(buildNotification("Opening .torrent…"))
                pendingCommands.incrementAndGet()
                scope.launch {
                    try {
                        engineMutex.withLock {
                            runCatching {
                                ensureEngineUnlocked().addTorrentBytes(bytes, null)
                                syncSnapshotsOnce()
                            }.onFailure { err ->
                                _lastError.value = err.message ?: "Invalid .torrent file"
                            }
                        }
                        startPolling()
                    } finally {
                        pendingCommands.decrementAndGet()
                    }
                }
            }

            ACTION_PAUSE -> {
                val id = intent.getStringExtra(EXTRA_TORRENT_ID)
                if (id.isNullOrBlank()) {
                    startForegroundCompat(buildNotification("Ready"))
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                startForegroundCompat(buildNotification("Pausing transfer…"))
                pendingCommands.incrementAndGet()
                scope.launch {
                    try {
                        engineMutex.withLock {
                            val eng = engineRef.get()
                            if (eng != null) {
                                runCatching { eng.pause(id) }
                                    .onFailure { _lastError.value = it.message }
                                syncSnapshotsOnce()
                            }
                        }
                    } finally {
                        pendingCommands.decrementAndGet()
                        stopIfIdle()
                    }
                }
            }

            ACTION_RESUME -> {
                val id = intent.getStringExtra(EXTRA_TORRENT_ID)
                if (id.isNullOrBlank()) {
                    startForegroundCompat(buildNotification("Ready"))
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                if (isBlockedByWifiOnly()) {
                    _lastError.value = "Wi-Fi only is enabled. Connect to Wi-Fi or turn it off in Settings."
                    startForegroundCompat(buildNotification("Waiting for Wi-Fi…"))
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                if (isBlockedByLowBattery()) {
                    _lastError.value = "Paused because battery is at or below 15%. Plug in or turn off in Settings."
                    startForegroundCompat(buildNotification("Waiting for battery…"))
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                startForegroundCompat(buildNotification("Resuming transfer…"))
                pendingCommands.incrementAndGet()
                scope.launch {
                    try {
                        engineMutex.withLock {
                            runCatching {
                                ensureEngineUnlocked().resume(id)
                                syncSnapshotsOnce()
                            }.onFailure { err ->
                                _lastError.value = err.message ?: "Failed to resume"
                            }
                        }
                        startPolling()
                    } finally {
                        pendingCommands.decrementAndGet()
                    }
                }
            }

            ACTION_PAUSE_ALL -> {
                startForegroundCompat(buildNotification("Pausing all transfers…"))
                pendingCommands.incrementAndGet()
                scope.launch {
                    try {
                        engineMutex.withLock {
                            val eng = engineRef.get()
                            if (eng != null) {
                                eng.snapshots().forEach { snap ->
                                    runCatching { eng.pause(snap.id) }
                                }
                                syncSnapshotsOnce()
                            }
                        }
                    } finally {
                        pendingCommands.decrementAndGet()
                        stopIfIdle()
                    }
                }
            }

            ACTION_RESUME_ALL -> {
                if (isBlockedByWifiOnly()) {
                    _lastError.value = "Wi-Fi only is enabled. Connect to Wi-Fi or turn it off in Settings."
                    startForegroundCompat(buildNotification("Waiting for Wi-Fi…"))
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                if (isBlockedByLowBattery()) {
                    _lastError.value = "Paused because battery is at or below 15%. Plug in or turn off in Settings."
                    startForegroundCompat(buildNotification("Waiting for battery…"))
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                startForegroundCompat(buildNotification("Resuming transfers…"))
                pendingCommands.incrementAndGet()
                scope.launch {
                    try {
                        engineMutex.withLock {
                            runCatching {
                                val eng = ensureEngineUnlocked()
                                eng.snapshots().forEach { snap ->
                                    if (snap.state is TorrentState.Paused || snap.state is TorrentState.Error) {
                                        runCatching { eng.resume(snap.id) }
                                    }
                                }
                                syncSnapshotsOnce()
                            }.onFailure { err ->
                                _lastError.value = err.message ?: "Failed to resume transfers"
                            }
                        }
                        startPolling()
                    } finally {
                        pendingCommands.decrementAndGet()
                    }
                }
            }

            ACTION_LIST_FILES -> {
                val id = intent.getStringExtra(EXTRA_TORRENT_ID)
                if (id.isNullOrBlank()) {
                    startForegroundCompat(buildNotification("Ready"))
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                startForegroundCompat(buildNotification("Reading torrent files…"))
                pendingCommands.incrementAndGet()
                scope.launch {
                    try {
                        engineMutex.withLock {
                            runCatching {
                                val files = ensureEngineUnlocked().listFiles(id)
                                _fileLists.value = _fileLists.value + (id to files)
                            }.onFailure { err ->
                                _lastError.value = err.message ?: "Unable to read file list"
                            }
                        }
                    } finally {
                        pendingCommands.decrementAndGet()
                        stopIfIdle()
                    }
                }
            }

            ACTION_REMOVE -> {
                val id = intent.getStringExtra(EXTRA_TORRENT_ID)
                if (id.isNullOrBlank()) {
                    startForegroundCompat(buildNotification("Ready"))
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                val deleteFiles = intent.getBooleanExtra(EXTRA_DELETE_FILES, false)
                startForegroundCompat(buildNotification("Removing transfer…"))
                pendingCommands.incrementAndGet()
                scope.launch {
                    try {
                        engineMutex.withLock {
                            runCatching {
                                ensureEngineUnlocked().remove(id, deleteFiles)
                                _fileLists.value = _fileLists.value - id
                                autoSavedAttemptedIds.remove(id)
                                FileExporter.forgetAutoSaved(applicationContext, id)
                                syncSnapshotsOnce()
                            }.onFailure { err ->
                                _lastError.value = err.message ?: "Failed to remove"
                            }
                        }
                    } finally {
                        pendingCommands.decrementAndGet()
                        stopIfIdle()
                    }
                }
            }

            ACTION_HYDRATE -> {
                startForegroundCompat(buildNotification("Loading saved transfers…"))
                pendingCommands.incrementAndGet()
                scope.launch {
                    try {
                        engineMutex.withLock {
                            runCatching {
                                ensureEngineUnlocked()
                                syncSnapshotsOnce()
                            }
                        }
                        startPolling()
                    } finally {
                        pendingCommands.decrementAndGet()
                    }
                }
            }

            ACTION_STOP_ALL -> {
                startForegroundCompat(buildNotification("Stopping engine…"))
                pendingCommands.incrementAndGet()
                scope.launch {
                    try {
                        engineMutex.withLock {
                            val eng = engineRef.get()
                            if (eng != null) {
                                eng.snapshots().forEach { snap ->
                                    runCatching { eng.pause(snap.id) }
                                }
                                syncSnapshotsOnce()
                            }
                        }
                    } finally {
                        pendingCommands.decrementAndGet()
                        stopIfIdle()
                    }
                }
            }

            ACTION_UPDATE_LIMITS -> {
                val settings = AppSettings.state.value
                startForegroundCompat(buildNotification("Updating speed limits…"))
                pendingCommands.incrementAndGet()
                scope.launch {
                    try {
                        engineMutex.withLock {
                            engineRef.get()?.let { eng ->
                                runCatching {
                                    eng.setRateLimits(settings.downloadLimitBps, settings.uploadLimitBps)
                                }.onFailure { _lastError.value = it.message }
                            }
                        }
                    } finally {
                        pendingCommands.decrementAndGet()
                        stopIfIdle()
                    }
                }
            }

            else -> {
                startForegroundCompat(buildNotification("Ready"))
                stopIfIdle()
            }
        }

        return START_NOT_STICKY
    }

    /**
     * Android 15 (API 35) invokes onTimeout() when cumulative dataSync time hits 6 hours/24h.
     * Dispatch engine shutdown off the Main Thread to avoid triggering an ANR.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        updateNotification("Paused by Android time limit — tap to resume.")
        shutdownAsync()
    }

    override fun onDestroy() {
        unregisterNetworkCallback()
        unregisterBatteryReceiver()
        pollJob?.cancel()
        releaseTransferLocks()
        val leftover = engineRef.getAndSet(null)
        if (leftover != null) {
            Thread({ leftover.shutdown() }, "kite-shutdown").start()
        }
        scope.cancel()
        super.onDestroy()
    }

    /** Must be called while holding `engineMutex`. */
    private fun ensureEngineUnlocked(): KiteEngine {
        val settings = AppSettings.state.value
        return engineRef.get() ?: KiteEngine(
            EngineConfig(
                downloadDir = FileExporter.getDownloadDir(this).absolutePath,
                stateDir = FileExporter.getStateDir(this).absolutePath,
                enableDht = settings.enableDht,
                stopSeedingOnComplete = settings.stopSeedingOnComplete,
                enableLsd = settings.enableLsd,
                enableUpnp = settings.enableUpnp,
                transportMode = settings.transport.coreMode,
                ipv4Only = settings.ipv4Only,
                peerLimit = settings.peerLimit.toUInt(),
                downloadLimitBps = settings.downloadLimitBps,
                uploadLimitBps = settings.uploadLimitBps,
                proxyUrl = settings.proxyUrl.trim().ifEmpty { null }
            )
        ).also {
            engineRef.set(it)
            _isEngineRunning.value = true
            acquireTransferLocks()
        }
    }

    private fun acquireTransferLocks() {
        if (wifiLock?.isHeld != true) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "KiteTorrent:TransferWifiLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        if (wakeLock?.isHeld != true) {
            val pm = applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KiteTorrent:TransferWakeLock")
                ?.apply {
                    setReferenceCounted(false)
                    acquire(6 * 60 * 60 * 1000L) // capped at 6h to match Android 15 dataSync budget
                }
        }
    }

    private fun releaseTransferLocks() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun pauseAllForPolicy(reason: String) {
        scope.launch {
            var pausedAny = false
            engineMutex.withLock {
                val eng = engineRef.get() ?: return@withLock
                eng.snapshots().forEach { snap ->
                    if (snap.state is TorrentState.Downloading ||
                        snap.state is TorrentState.Initializing ||
                        snap.state is TorrentState.FetchingMetadata
                    ) {
                        runCatching { eng.pause(snap.id) }
                        pausedAny = true
                    }
                }
                if (pausedAny) {
                    syncSnapshotsOnce()
                    _lastError.value = reason
                }
            }
            if (pausedAny) {
                stopIfIdle()
            }
        }
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        connectivityManager = cm
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (AppSettings.state.value.wifiOnly &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                ) {
                    pauseAllForPolicy("Paused automatically: Wi-Fi only is enabled.")
                }
            }

            override fun onLost(network: Network) {
                if (AppSettings.state.value.wifiOnly && isBlockedByWifiOnly()) {
                    pauseAllForPolicy("Paused automatically: Wi-Fi connection lost.")
                }
            }
        }
        networkCallback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        runCatching { connectivityManager?.unregisterNetworkCallback(cb) }
        networkCallback = null
    }

    private fun isBlockedByWifiOnly(): Boolean {
        if (!AppSettings.state.value.wifiOnly) return false
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val active = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(active) ?: return true
        return !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun isBatteryLow(intent: Intent?): Boolean {
        if (intent == null) return false
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        if (charging) return false
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return false
        return ((level * 100f) / scale).toInt() <= 15
    }

    private fun isBlockedByLowBattery(): Boolean {
        if (!AppSettings.state.value.pauseOnLowBattery) return false
        val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return isBatteryLow(sticky)
    }

    private fun registerBatteryReceiver() {
        if (batteryReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (AppSettings.state.value.pauseOnLowBattery && isBatteryLow(intent)) {
                    scope.launch {
                        engineMutex.withLock {
                            val eng = engineRef.get() ?: return@withLock
                            var pausedAny = false
                            eng.snapshots().forEach { snap ->
                                if (snap.state is TorrentState.Downloading ||
                                    snap.state is TorrentState.Initializing ||
                                    snap.state is TorrentState.FetchingMetadata
                                ) {
                                    runCatching { eng.pause(snap.id) }
                                    pausedAny = true
                                }
                            }
                            if (pausedAny) {
                                syncSnapshotsOnce()
                                _lastError.value = "Paused automatically: battery is at or below 15%."
                            }
                        }
                        stopIfIdle()
                    }
                }
            }
        }
        batteryReceiver = receiver
        runCatching {
            // ACTION_BATTERY_CHANGED is a protected system broadcast; RECEIVER_NOT_EXPORTED blocks delivery from system_server.
            ContextCompat.registerReceiver(
                this,
                receiver,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_EXPORTED
            )
        }
    }

    private fun unregisterBatteryReceiver() {
        val receiver = batteryReceiver ?: return
        runCatching { unregisterReceiver(receiver) }
        batteryReceiver = null
    }

    private suspend fun syncSnapshotsOnce(): List<TorrentSnapshot> {
        // Never wipe cached UI snapshots when engine is momentarily stopped/restarting.
        val eng = engineRef.get() ?: return _snapshots.value
        val current = eng.snapshots()
        if (_snapshots.value != current) {
            _snapshots.value = current
        }

        val totalDown = current.sumOf { it.downloadBps }
        val prevHistory = _speedHistory.value
        if (totalDown > 0uL || prevHistory.lastOrNull() != 0uL || prevHistory.isEmpty()) {
            _speedHistory.value = (prevHistory + totalDown).takeLast(36)
        }

        if (AppSettings.state.value.maxConcurrentDownloads > 0) {
            val maxActive = AppSettings.state.value.maxConcurrentDownloads
            val activeDownloads = current.filter {
                it.state is TorrentState.Downloading ||
                    it.state is TorrentState.Initializing ||
                    it.state is TorrentState.FetchingMetadata
            }
            if (activeDownloads.size > maxActive) {
                activeDownloads.drop(maxActive).forEach { excess ->
                    runCatching { engineRef.get()?.pause(excess.id) }
                }
            }
        }

        if (AppSettings.state.value.autoSaveOnComplete) {
            current.forEach { snap ->
                val done = snap.state is TorrentState.Completed || snap.state is TorrentState.Seeding
                val path = snap.primaryFilePath
                if (done && path != null &&
                    !FileExporter.hasAutoSaved(applicationContext, snap.id) &&
                    autoSavedAttemptedIds.add(snap.id)
                ) {
                    FileExporter.startExport(applicationContext, snap.id, path) {}
                }
            }
        }
        return current
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            var idleTicks = 0
            while (isActive) {
                val current = engineMutex.withLock { syncSnapshotsOnce() }
                val activeCount = current.count {
                    it.state is TorrentState.Downloading ||
                        it.state is TorrentState.Initializing ||
                        it.state is TorrentState.FetchingMetadata ||
                        it.state is TorrentState.Seeding
                }

                if ((current.isEmpty() || activeCount == 0) && pendingCommands.get() == 0) {
                    idleTicks += 1
                    // Keep engine warm for 5s so rapid Pause+Play doesn't thrash Tokio/Session restarts.
                    if (idleTicks >= 5 && shutdownLocked(force = false)) {
                        return@launch
                    }
                } else {
                    idleTicks = 0
                }

                val totalDown = current.sumOf { it.downloadBps }
                val totalUp = current.sumOf { it.uploadBps }
                val text = "$activeCount active · ↓ ${FileExporter.formatSpeed(totalDown)} · ↑ ${FileExporter.formatSpeed(totalUp)}"
                val now = android.os.SystemClock.elapsedRealtime()
                if (text != lastNotificationText && (now - lastNotificationAtMs >= 2000L || lastNotificationText == null)) {
                    lastNotificationText = text
                    lastNotificationAtMs = now
                    updateNotification(text)
                }
                delay(1000L)
            }
        }
    }

    private fun stopIfIdle() {
        if (engineRef.get() != null) {
            // Let pollJob shut down cleanly after the 5s idle grace window so rapid Pause+Play stays instant.
            startPolling()
        } else {
            scope.launch {
                shutdownLocked(force = false)
            }
        }
    }

    private fun shutdownAsync() {
        scope.launch { shutdownLocked(force = true) }
    }

    private suspend fun shutdownLocked(force: Boolean): Boolean = withContext(NonCancellable) {
        val didShutdown = engineMutex.withLock {
            if (!force) {
                if (pendingCommands.get() > 0) return@withLock false
                val list = engineRef.get()?.snapshots() ?: _snapshots.value
                val activeCount = list.count {
                    it.state is TorrentState.Downloading ||
                        it.state is TorrentState.Initializing ||
                        it.state is TorrentState.FetchingMetadata ||
                        it.state is TorrentState.Seeding
                }
                if (activeCount > 0) return@withLock false
            }
            lastNotificationText = null
            lastNotificationAtMs = 0L
            engineRef.getAndSet(null)?.shutdown()
            _isEngineRunning.value = false
            releaseTransferLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            val sid = latestStartId.get()
            if (sid > 0 && !force) {
                stopSelf(sid)
            } else {
                stopSelf()
            }
            true
        }
        if (didShutdown) {
            pollJob?.cancel()
            pollJob = null
        }
        didShutdown
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val pauseAllIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, TorrentForegroundService::class.java).apply { action = ACTION_PAUSE_ALL },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, TorrentForegroundService::class.java).apply { action = ACTION_STOP_ALL },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("KiteTorrent")
            .setContentText(text)
            .setContentIntent(openIntent)
            .addAction(0, "Pause all", pauseAllIntent)
            .addAction(0, "Stop", stopIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Active Downloads",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val ACTION_ADD_MAGNET = "dev.thelinuxdev.kitetorrent.ADD_MAGNET"
        const val ACTION_ADD_TORRENT_BYTES = "dev.thelinuxdev.kitetorrent.ADD_TORRENT_BYTES"
        const val ACTION_PAUSE = "dev.thelinuxdev.kitetorrent.PAUSE"
        const val ACTION_RESUME = "dev.thelinuxdev.kitetorrent.RESUME"
        const val ACTION_PAUSE_ALL = "dev.thelinuxdev.kitetorrent.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "dev.thelinuxdev.kitetorrent.RESUME_ALL"
        const val ACTION_LIST_FILES = "dev.thelinuxdev.kitetorrent.LIST_FILES"
        const val ACTION_REMOVE = "dev.thelinuxdev.kitetorrent.REMOVE"
        const val ACTION_HYDRATE = "dev.thelinuxdev.kitetorrent.HYDRATE"
        const val ACTION_STOP_ALL = "dev.thelinuxdev.kitetorrent.STOP_ALL"
        const val ACTION_UPDATE_LIMITS = "dev.thelinuxdev.kitetorrent.UPDATE_LIMITS"

        const val EXTRA_MAGNET_URI = "magnet_uri"
        const val EXTRA_TORRENT_BYTES = "torrent_bytes"
        const val EXTRA_TORRENT_ID = "torrent_id"
        const val EXTRA_DELETE_FILES = "delete_files"

        private const val CHANNEL_ID = "kitetorrent_downloads"
        private const val NOTIFICATION_ID = 1001

        private val _snapshots = MutableStateFlow<List<TorrentSnapshot>>(emptyList())
        val snapshots: StateFlow<List<TorrentSnapshot>> = _snapshots.asStateFlow()

        private val _speedHistory = MutableStateFlow<List<ULong>>(emptyList())
        val speedHistory: StateFlow<List<ULong>> = _speedHistory.asStateFlow()

        private val _fileLists = MutableStateFlow<Map<String, List<TorrentFile>>>(emptyMap())
        val fileLists: StateFlow<Map<String, List<TorrentFile>>> = _fileLists.asStateFlow()

        private val _lastError = MutableStateFlow<String?>(null)
        val lastError: StateFlow<String?> = _lastError.asStateFlow()

        private val _isEngineRunning = MutableStateFlow(false)

        fun clearError() {
            _lastError.value = null
        }

        /**
         * Avoids starting a Foreground Service just to update rate limits while idle.
         * When running, sends ACTION_UPDATE_LIMITS (which enters foreground safely).
         */
        fun sendLimitsUpdateIfRunning(context: Context) {
            if (_isEngineRunning.value) {
                sendAction(
                    context,
                    Intent(context, TorrentForegroundService::class.java).apply {
                        action = ACTION_UPDATE_LIMITS
                    }
                )
            }
        }

        fun sendAction(context: Context, intent: Intent) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
