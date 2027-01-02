package dev.thelinuxdev.kitetorrent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import dev.thelinuxdev.kitetorrent.MainActivity
import dev.thelinuxdev.kitetorrent.data.FileExporter
import uniffi.kitetorrent_core.TorrentSnapshot

internal object Notifications {
    const val ACTIVE_CHANNEL = "kitetorrent_downloads"
    private const val EVENT_CHANNEL = "kitetorrent_events"
    const val ACTIVE_ID = 1001
    private const val RESUME_ID = 1002

    fun createChannels(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannels(
            listOf(
                NotificationChannel(ACTIVE_CHANNEL, "Active Downloads", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(EVENT_CHANNEL, "Finished and paused downloads", NotificationManager.IMPORTANCE_DEFAULT)
            )
        )
    }

    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun event(context: Context, id: Int, title: String, text: String) {
        createChannels(context)
        val n = NotificationCompat.Builder(context, EVENT_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(if (id == ACTIVE_ID) id + 2 else id, n)
    }

    fun tapToResume(context: Context, title: String, text: String) = event(context, RESUME_ID, title, text)

    fun clearResume(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(RESUME_ID)
    }
}

/**
 * Keeps the process alive (type dataSync) while [Transfers] has work. All engine state lives in
 * [Transfers]; this class only owns the notification, wake locks and network callbacks.
 */
class TorrentForegroundService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wakeLockAt = 0L
    private var lastText: String? = null
    private var latestStartId = 0
    private var keepWanted = true
    private var destroyed = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        private var last: Pair<Network, Boolean>? = null
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val now = network to caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            if (now != last) {
                last = now
                Transfers.recheck()
            }
        }

        override fun onLost(network: Network) {
            last = null
            Transfers.recheck()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Transfers.init(this)
        Notifications.createChannels(this)
        runCatching {
            getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(networkCallback)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        try {
            startForeground(Notifications.ACTIVE_ID, build(lastText ?: "Starting…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: RuntimeException) {
            Notifications.tapToResume(this, "Downloads paused", "Tap to resume your downloads.")
            stopSelf()
            return START_NOT_STICKY
        }
        Notifications.clearResume(this)
        Transfers.attach(this, startId)
        when (intent?.action) {
            ACTION_PAUSE_ALL -> Transfers.pauseAll()
            ACTION_STOP_ALL -> Transfers.stopAll()
        }
        return START_NOT_STICKY
    }

    /** Android 15 calls this when the 6-hour dataSync budget runs out. The service must stop within seconds. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        keepWanted = false
        Notifications.tapToResume(this, "Paused by Android's time limit", "Open KiteTorrent and tap Resume all to continue.")
        Transfers.detach(this, keepWanted = false)
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        destroyed = true
        runCatching {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(networkCallback)
        }
        releaseLocks()
        Transfers.detach(this, keepWanted)
        super.onDestroy()
    }

    internal fun finish(startId: Int) {
        main.post {
            if (destroyed || startId != latestStartId) return@post
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        }
    }

    internal fun update(list: List<TorrentSnapshot>, busy: Boolean) {
        val active = list.count { it.state.isActive }
        val text = when {
            active > 0 -> "$active active · ↓ ${FileExporter.formatSpeed(list.sumOf { it.downloadBps })} · " +
                "↑ ${FileExporter.formatSpeed(list.sumOf { it.uploadBps })}"
            FileExporter.hasActiveExports -> "Saving to Downloads…"
            else -> Transfers.queue.value.labels.values.firstOrNull() ?: "Idle"
        }
        main.post {
            if (destroyed) return@post
            if (busy) acquireLocks() else releaseLocks()
            if (text != lastText) {
                lastText = text
                getSystemService(NotificationManager::class.java)?.notify(Notifications.ACTIVE_ID, build(text))
            }
        }
    }

    private fun acquireLocks() {
        if (wifiLock?.isHeld != true) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            // HIGH_PERF keeps Wi-Fi awake with the screen off on Android 10-13; newer versions map it to LOW_LATENCY.
            @Suppress("DEPRECATION")
            wifiLock = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "KiteTorrent:TransferWifiLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        val now = SystemClock.elapsedRealtime()
        if (wakeLock?.isHeld != true || now - wakeLockAt > WAKE_LOCK_MS / 2) {
            val lock = wakeLock ?: getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KiteTorrent:TransferWakeLock")
                ?.apply { setReferenceCounted(false) }
            lock?.acquire(WAKE_LOCK_MS)
            wakeLock = lock
            wakeLockAt = now
        }
    }

    private fun releaseLocks() {
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wifiLock = null
        wakeLock = null
    }

    private fun action(code: Int, action: String): PendingIntent = PendingIntent.getService(
        this,
        code,
        Intent(this, TorrentForegroundService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun build(text: String): Notification =
        NotificationCompat.Builder(this, Notifications.ACTIVE_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("KiteTorrent")
            .setContentText(text)
            .setContentIntent(Notifications.openApp(this))
            .addAction(0, "Pause all", action(1, ACTION_PAUSE_ALL))
            .addAction(0, "Stop engine", action(2, ACTION_STOP_ALL))
            .setOngoing(true)
            .setSilent(true)
            .build()

    private companion object {
        const val ACTION_PAUSE_ALL = "dev.thelinuxdev.kitetorrent.PAUSE_ALL"
        const val ACTION_STOP_ALL = "dev.thelinuxdev.kitetorrent.STOP_ALL"
        const val WAKE_LOCK_MS = 30 * 60 * 1000L
    }
}
