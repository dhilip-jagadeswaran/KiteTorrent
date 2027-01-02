package dev.thelinuxdev.kitetorrent.data

import android.content.Context
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uniffi.kitetorrent_core.EncryptionMode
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

enum class EncryptionPreference(val label: String, val summary: String, val coreMode: EncryptionMode) {
    AUTO("Auto", "Encrypt only for peers that need it, to save battery.", EncryptionMode.AUTO),
    REQUIRE("Require", "Only encrypted peers. Uses more battery and may find fewer peers.", EncryptionMode.REQUIRE),
    OFF("Off", "Never encrypt. Peers that require encryption can't connect.", EncryptionMode.OFF)
}

data class KiteSettings(
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    val stopSeedingOnComplete: Boolean = true,
    val wifiOnly: Boolean = true,
    val enableDht: Boolean = true,
    val extraTrackers: Boolean = true,
    val autoSaveOnComplete: Boolean = true,
    val pauseOnLowBattery: Boolean = true,
    val downloadLimitMbps: Float = 0f,
    val uploadLimitMbps: Float = 0f,
    val peerLimit: Int = 100,
    val maxConcurrentDownloads: Int = 3,
    val enableLsd: Boolean = false,
    val enableUpnp: Boolean = true,
    val transport: TransportPreference = TransportPreference.BOTH,
    val encryption: EncryptionPreference = EncryptionPreference.AUTO,
    val ipv4Only: Boolean = false,
    val proxyUrl: String = "",
    val requireVpn: Boolean = false,
    val useDeviceFont: Boolean = false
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
    private const val KEY_EXTRA_TRACKERS = "extra_trackers"
    private const val KEY_AUTO_SAVE = "auto_save_on_complete"
    private const val KEY_LOW_BATTERY = "pause_on_low_battery"
    private const val KEY_DL_LIMIT = "download_limit_mbps"
    private const val KEY_UL_LIMIT = "upload_limit_mbps"
    private const val KEY_PEER_LIMIT = "peer_limit"
    private const val KEY_MAX_CONCURRENT = "max_concurrent_downloads"
    private const val KEY_ENABLE_LSD = "enable_lsd"
    private const val KEY_ENABLE_UPNP = "enable_upnp"
    private const val KEY_TRANSPORT = "transport_mode"
    private const val KEY_ENCRYPTION = "encryption_mode"
    private const val KEY_IPV4_ONLY = "ipv4_only"
    private const val KEY_PROXY_URL = "proxy_url"
    private const val KEY_REQUIRE_VPN = "require_vpn"
    private const val KEY_DEVICE_FONT = "use_device_font"

    /** Slider stops in MB/s; the last stop (0) means unlimited. */
    val LIMIT_STEPS = listOf(0.05f, 0.1f, 0.25f, 0.5f, 1f, 2f, 3f, 5f, 10f, 15f, 20f, 30f, 50f, 100f, 0f)

    private val _state = MutableStateFlow(KiteSettings())
    val state: StateFlow<KiteSettings> = _state.asStateFlow()

    fun load(context: Context): KiteSettings {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val d = KiteSettings()
        val themeMode = runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME, null)!!) }.getOrDefault(d.themeMode)
        val transport = runCatching { TransportPreference.valueOf(prefs.getString(KEY_TRANSPORT, null)!!) }
            .getOrDefault(d.transport)
        val encryption = runCatching { EncryptionPreference.valueOf(prefs.getString(KEY_ENCRYPTION, null)!!) }
            .getOrDefault(d.encryption)
        val loaded = KiteSettings(
            themeMode = themeMode,
            stopSeedingOnComplete = prefs.getBoolean(KEY_STOP_SEED, d.stopSeedingOnComplete),
            wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, d.wifiOnly),
            enableDht = prefs.getBoolean(KEY_ENABLE_DHT, d.enableDht),
            extraTrackers = prefs.getBoolean(KEY_EXTRA_TRACKERS, d.extraTrackers),
            autoSaveOnComplete = prefs.getBoolean(KEY_AUTO_SAVE, d.autoSaveOnComplete),
            pauseOnLowBattery = prefs.getBoolean(KEY_LOW_BATTERY, d.pauseOnLowBattery),
            downloadLimitMbps = prefs.getFloat(KEY_DL_LIMIT, 0f).coerceIn(0f, 100f),
            uploadLimitMbps = prefs.getFloat(KEY_UL_LIMIT, 0f).coerceIn(0f, 100f),
            peerLimit = prefs.getInt(KEY_PEER_LIMIT, d.peerLimit).coerceIn(20, 500),
            maxConcurrentDownloads = prefs.getInt(KEY_MAX_CONCURRENT, d.maxConcurrentDownloads).coerceIn(0, 10),
            enableLsd = prefs.getBoolean(KEY_ENABLE_LSD, d.enableLsd),
            enableUpnp = prefs.getBoolean(KEY_ENABLE_UPNP, d.enableUpnp),
            transport = transport,
            encryption = encryption,
            ipv4Only = prefs.getBoolean(KEY_IPV4_ONLY, d.ipv4Only),
            proxyUrl = prefs.getString(KEY_PROXY_URL, "") ?: "",
            requireVpn = prefs.getBoolean(KEY_REQUIRE_VPN, d.requireVpn),
            useDeviceFont = prefs.getBoolean(KEY_DEVICE_FONT, d.useDeviceFont)
        )
        _state.value = loaded
        return loaded
    }

    @Synchronized
    fun update(context: Context, transform: (KiteSettings) -> KiteSettings): KiteSettings {
        val next = transform(_state.value)
        _state.value = next
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, next.themeMode.name)
            .putBoolean(KEY_STOP_SEED, next.stopSeedingOnComplete)
            .putBoolean(KEY_WIFI_ONLY, next.wifiOnly)
            .putBoolean(KEY_ENABLE_DHT, next.enableDht)
            .putBoolean(KEY_EXTRA_TRACKERS, next.extraTrackers)
            .putBoolean(KEY_AUTO_SAVE, next.autoSaveOnComplete)
            .putBoolean(KEY_LOW_BATTERY, next.pauseOnLowBattery)
            .putFloat(KEY_DL_LIMIT, next.downloadLimitMbps.coerceIn(0f, 100f))
            .putFloat(KEY_UL_LIMIT, next.uploadLimitMbps.coerceIn(0f, 100f))
            .putInt(KEY_PEER_LIMIT, next.peerLimit.coerceIn(20, 500))
            .putInt(KEY_MAX_CONCURRENT, next.maxConcurrentDownloads.coerceIn(0, 10))
            .putBoolean(KEY_ENABLE_LSD, next.enableLsd)
            .putBoolean(KEY_ENABLE_UPNP, next.enableUpnp)
            .putString(KEY_TRANSPORT, next.transport.name)
            .putString(KEY_ENCRYPTION, next.encryption.name)
            .putBoolean(KEY_IPV4_ONLY, next.ipv4Only)
            .putString(KEY_PROXY_URL, next.proxyUrl.trim())
            .putBoolean(KEY_REQUIRE_VPN, next.requireVpn)
            .putBoolean(KEY_DEVICE_FONT, next.useDeviceFont)
            .apply()
        return next
    }

    fun limitStepIndex(mbps: Float): Int =
        if (mbps <= 0f) LIMIT_STEPS.lastIndex
        else LIMIT_STEPS.dropLast(1).indices.minBy { kotlin.math.abs(LIMIT_STEPS[it] - mbps) }

    fun formatLimit(mbps: Float): String = when {
        mbps <= 0f -> "Unlimited"
        mbps < 1f -> "${(mbps * 1000).roundToInt()} KB/s"
        mbps % 1f == 0f -> "${mbps.toInt()} MB/s"
        else -> "%.1f MB/s".format(mbps)
    }
}
