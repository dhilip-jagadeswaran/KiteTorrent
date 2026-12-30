package dev.thelinuxdev.kitetorrent.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uniffi.kitetorrent_core.TransportMode

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
    AMOLED("AMOLED")
}

enum class TransportPreference(val label: String, val coreMode: TransportMode) {
    BOTH("TCP + µTP", TransportMode.TCP_AND_UTP),
    TCP_ONLY("TCP only", TransportMode.TCP_ONLY),
    UTP_ONLY("µTP only", TransportMode.UTP_ONLY)
}

/**
 * Default settings are tuned for maximum throughput ("max throttle"):
 * - Unlimited download/upload caps (0 MB/s)
 * - 250 peers/torrent, unlimited concurrent queue (0)
 * - DHT + LSD + UPnP enabled, dual-stack TCP + µTP
 */
data class KiteSettings(
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    val stopSeedingOnComplete: Boolean = true,
    val wifiOnly: Boolean = false,
    val enableDht: Boolean = true,
    val autoSaveOnComplete: Boolean = true,
    val pauseOnLowBattery: Boolean = false,
    val downloadLimitMbps: Float = 0f,
    val uploadLimitMbps: Float = 0f,
    val peerLimit: Int = 250,
    val maxConcurrentDownloads: Int = 0,
    val enableLsd: Boolean = true,
    val enableUpnp: Boolean = true,
    val transport: TransportPreference = TransportPreference.BOTH,
    val ipv4Only: Boolean = false,
    val proxyUrl: String = ""
) {
    val downloadLimitBps: UInt
        get() = if (downloadLimitMbps <= 0f) 0u else (downloadLimitMbps * 1_000_000f).toUInt()

    val uploadLimitBps: UInt
        get() = if (uploadLimitMbps <= 0f) 0u else (uploadLimitMbps * 1_000_000f).toUInt()
}

object AppSettings {
    private const val PREFS_NAME = "kitetorrent_prefs"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_STOP_SEED = "stop_seeding_on_complete"
    private const val KEY_WIFI_ONLY = "wifi_only"
    private const val KEY_ENABLE_DHT = "enable_dht"
    private const val KEY_AUTO_SAVE = "auto_save_on_complete"
    private const val KEY_LOW_BATTERY = "pause_on_low_battery"
    private const val KEY_DL_LIMIT = "download_limit_mbps"
    private const val KEY_UL_LIMIT = "upload_limit_mbps"
    private const val KEY_PEER_LIMIT = "peer_limit"
    private const val KEY_MAX_CONCURRENT = "max_concurrent_downloads"
    private const val KEY_ENABLE_LSD = "enable_lsd"
    private const val KEY_ENABLE_UPNP = "enable_upnp"
    private const val KEY_TRANSPORT = "transport_mode"
    private const val KEY_IPV4_ONLY = "ipv4_only"
    private const val KEY_PROXY_URL = "proxy_url"

    private val _state = MutableStateFlow(KiteSettings())
    val state: StateFlow<KiteSettings> = _state.asStateFlow()

    fun load(context: Context): KiteSettings {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val themeName = prefs.getString(KEY_THEME, ThemeMode.LIGHT.name) ?: ThemeMode.LIGHT.name
        val themeMode = runCatching { ThemeMode.valueOf(themeName) }.getOrDefault(ThemeMode.LIGHT)
        val transportName = prefs.getString(KEY_TRANSPORT, TransportPreference.BOTH.name)
            ?: TransportPreference.BOTH.name
        val transport = runCatching { TransportPreference.valueOf(transportName) }
            .getOrDefault(TransportPreference.BOTH)
        val loaded = KiteSettings(
            themeMode = themeMode,
            stopSeedingOnComplete = prefs.getBoolean(KEY_STOP_SEED, true),
            wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, false),
            enableDht = prefs.getBoolean(KEY_ENABLE_DHT, true),
            autoSaveOnComplete = prefs.getBoolean(KEY_AUTO_SAVE, true),
            pauseOnLowBattery = prefs.getBoolean(KEY_LOW_BATTERY, false),
            downloadLimitMbps = prefs.getFloat(KEY_DL_LIMIT, 0f).coerceIn(0f, 100f),
            uploadLimitMbps = prefs.getFloat(KEY_UL_LIMIT, 0f).coerceIn(0f, 100f),
            peerLimit = prefs.getInt(KEY_PEER_LIMIT, 250).coerceIn(20, 500),
            maxConcurrentDownloads = prefs.getInt(KEY_MAX_CONCURRENT, 0).coerceIn(0, 10),
            enableLsd = prefs.getBoolean(KEY_ENABLE_LSD, true),
            enableUpnp = prefs.getBoolean(KEY_ENABLE_UPNP, true),
            transport = transport,
            ipv4Only = prefs.getBoolean(KEY_IPV4_ONLY, false),
            proxyUrl = prefs.getString(KEY_PROXY_URL, "") ?: ""
        )
        _state.value = loaded
        return loaded
    }

    fun update(context: Context, transform: (KiteSettings) -> KiteSettings): KiteSettings {
        val next = transform(_state.value)
        _state.value = next
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, next.themeMode.name)
            .putBoolean(KEY_STOP_SEED, next.stopSeedingOnComplete)
            .putBoolean(KEY_WIFI_ONLY, next.wifiOnly)
            .putBoolean(KEY_ENABLE_DHT, next.enableDht)
            .putBoolean(KEY_AUTO_SAVE, next.autoSaveOnComplete)
            .putBoolean(KEY_LOW_BATTERY, next.pauseOnLowBattery)
            .putFloat(KEY_DL_LIMIT, next.downloadLimitMbps.coerceIn(0f, 100f))
            .putFloat(KEY_UL_LIMIT, next.uploadLimitMbps.coerceIn(0f, 100f))
            .putInt(KEY_PEER_LIMIT, next.peerLimit.coerceIn(20, 500))
            .putInt(KEY_MAX_CONCURRENT, next.maxConcurrentDownloads.coerceIn(0, 10))
            .putBoolean(KEY_ENABLE_LSD, next.enableLsd)
            .putBoolean(KEY_ENABLE_UPNP, next.enableUpnp)
            .putString(KEY_TRANSPORT, next.transport.name)
            .putBoolean(KEY_IPV4_ONLY, next.ipv4Only)
            .putString(KEY_PROXY_URL, next.proxyUrl.trim())
            .apply()
        return next
    }

    fun formatLimit(mbps: Float): String = when {
        mbps <= 0f -> "Unlimited"
        mbps % 1f == 0f -> "${mbps.toInt()} MB/s"
        else -> "%.1f MB/s".format(mbps)
    }
}
