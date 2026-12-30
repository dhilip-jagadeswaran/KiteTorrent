package dev.thelinuxdev.kitetorrent

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import dev.thelinuxdev.kitetorrent.data.AppSettings
import dev.thelinuxdev.kitetorrent.data.FileExporter
import dev.thelinuxdev.kitetorrent.data.ThemeMode
import dev.thelinuxdev.kitetorrent.service.TorrentForegroundService
import dev.thelinuxdev.kitetorrent.ui.AddTorrentSheet
import dev.thelinuxdev.kitetorrent.ui.DownloadArrowIcon
import dev.thelinuxdev.kitetorrent.ui.DownloadCard
import dev.thelinuxdev.kitetorrent.ui.EmptyFirstRunView
import dev.thelinuxdev.kitetorrent.ui.FolderIcon
import dev.thelinuxdev.kitetorrent.ui.InspectorPane
import dev.thelinuxdev.kitetorrent.ui.KiteFonts
import dev.thelinuxdev.kitetorrent.ui.KiteHeaderMark
import dev.thelinuxdev.kitetorrent.ui.KiteTheme
import dev.thelinuxdev.kitetorrent.ui.KiteTorrentTheme
import dev.thelinuxdev.kitetorrent.ui.LibraryScreen
import dev.thelinuxdev.kitetorrent.ui.MoonIcon
import dev.thelinuxdev.kitetorrent.ui.PauseIcon
import dev.thelinuxdev.kitetorrent.ui.PlayIcon
import dev.thelinuxdev.kitetorrent.ui.SearchGlyph
import dev.thelinuxdev.kitetorrent.ui.SettingsScreen
import dev.thelinuxdev.kitetorrent.ui.SortGlyph
import dev.thelinuxdev.kitetorrent.ui.StatsPanelGlyph
import dev.thelinuxdev.kitetorrent.ui.SunIcon
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.kitetorrent_core.TorrentSnapshot
import uniffi.kitetorrent_core.TorrentState

private enum class AppTab(val label: String) {
    DOWNLOADS("Downloads"),
    LIBRARY("Library"),
    SETTINGS("Settings")
}

private enum class SortOrder(val label: String) {
    SPEED("Speed"),
    PROGRESS("Progress"),
    NAME("Name"),
    SIZE("Size")
}

private enum class InspectorMode {
    HIDDEN,
    SPLIT,
    EXPANDED
}

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        requestNotificationsIfNeeded()
        handleIncomingIntent(intent)

        if (intent?.data == null && TorrentForegroundService.snapshots.value.isEmpty()) {
            val stateDir = FileExporter.getStateDir(this)
            if (stateDir.listFiles()?.isNotEmpty() == true) {
                TorrentForegroundService.sendAction(
                    this,
                    Intent(this, TorrentForegroundService::class.java).apply {
                        action = TorrentForegroundService.ACTION_HYDRATE
                    }
                )
            }
        }

        setContent {
            val settings by AppSettings.state.collectAsState()
            KiteTorrentTheme(mode = settings.themeMode) {
                val p = KiteTheme.palette
                val view = LocalView.current
                SideEffect {
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !p.isDark
                    controller.isAppearanceLightNavigationBars = !p.isDark
                }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = p.background
                ) {
                    KiteTorrentApp()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val data = intent?.data ?: return
        // Clear data so configuration changes never re-prompt for the same external intent.
        intent.data = null
        when (data.scheme?.lowercase()) {
            "magnet" -> {
                pendingExternalIntent.value = PendingExternalDownload.Magnet(data.toString())
            }

            "content" -> {
                pendingExternalIntent.value = PendingExternalDownload.TorrentUri(data)
            }
        }
    }

    companion object {
        internal val pendingExternalIntent = kotlinx.coroutines.flow.MutableStateFlow<PendingExternalDownload?>(null)
    }
}

internal sealed interface PendingExternalDownload {
    data class Magnet(val uri: String) : PendingExternalDownload
    data class TorrentUri(val uri: Uri) : PendingExternalDownload
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KiteTorrentApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = KiteTheme.palette

    val snapshots by TorrentForegroundService.snapshots.collectAsState()
    val speedHistory by TorrentForegroundService.speedHistory.collectAsState()
    val exports by FileExporter.exports.collectAsState()
    val fileLists by TorrentForegroundService.fileLists.collectAsState()
    val settings by AppSettings.state.collectAsState()
    val lastError by TorrentForegroundService.lastError.collectAsState()
    val pendingExternal by MainActivity.pendingExternalIntent.collectAsState()

    var currentTab by remember { mutableStateOf(AppTab.DOWNLOADS) }
    var searchQuery by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf(SortOrder.SPEED) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var inspectorMode by remember { mutableStateOf(InspectorMode.HIDDEN) }
    var showAddSheet by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<TorrentSnapshot?>(null) }
    var magnetInput by remember { mutableStateOf("") }

    val torrentFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch { importTorrentUri(context, uri) }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var batteryHealthy by remember {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        mutableStateOf(pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false)
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                batteryHealthy = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val downloadItems = remember(snapshots, searchQuery, sortOrder) {
        val filtered = if (searchQuery.isBlank()) snapshots else {
            snapshots.filter { it.name.contains(searchQuery.trim(), ignoreCase = true) }
        }
        when (sortOrder) {
            SortOrder.SPEED -> filtered.sortedByDescending { it.downloadBps }
            SortOrder.PROGRESS -> filtered.sortedByDescending {
                if (it.totalBytes > 0uL) it.downloadedBytes.toFloat() / it.totalBytes.toFloat() else 0f
            }
            SortOrder.NAME -> filtered.sortedBy { it.name.lowercase() }
            SortOrder.SIZE -> filtered.sortedByDescending { it.totalBytes }
        }
    }

    val completedItems = remember(snapshots) {
        snapshots.filter { it.state is TorrentState.Completed || it.state is TorrentState.Seeding }
    }

    LaunchedEffect(downloadItems) {
        if (selectedId == null || downloadItems.none { it.id == selectedId }) {
            selectedId = downloadItems.firstOrNull()?.id
        }
    }

    val selectedItem = downloadItems.firstOrNull { it.id == selectedId }
    val activeCount = snapshots.count {
        it.state is TorrentState.Downloading ||
            it.state is TorrentState.Initializing ||
            it.state is TorrentState.FetchingMetadata ||
            it.state is TorrentState.Seeding
    }
    val totalDownBps = snapshots.sumOf { it.downloadBps }

    val sendPause: (String) -> Unit = { id ->
        TorrentForegroundService.sendAction(
            context,
            Intent(context, TorrentForegroundService::class.java).apply {
                action = TorrentForegroundService.ACTION_PAUSE
                putExtra(TorrentForegroundService.EXTRA_TORRENT_ID, id)
            }
        )
    }
    val sendResume: (String) -> Unit = { id ->
        TorrentForegroundService.sendAction(
            context,
            Intent(context, TorrentForegroundService::class.java).apply {
                action = TorrentForegroundService.ACTION_RESUME
                putExtra(TorrentForegroundService.EXTRA_TORRENT_ID, id)
            }
        )
    }
    val sendLoadFiles: (String) -> Unit = { id ->
        TorrentForegroundService.sendAction(
            context,
            Intent(context, TorrentForegroundService::class.java).apply {
                action = TorrentForegroundService.ACTION_LIST_FILES
                putExtra(TorrentForegroundService.EXTRA_TORRENT_ID, id)
            }
        )
    }
    val handleOpen: (String) -> Unit = { path ->
        if (!FileExporter.openWithExternalApp(context, File(path))) {
            Toast.makeText(
                context,
                "No app can open this file type — saved in Downloads/KiteTorrent",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
    val handleShare: (String) -> Unit = { path ->
        if (!FileExporter.shareFile(context, File(path))) {
            Toast.makeText(context, "Unable to share file", Toast.LENGTH_SHORT).show()
        }
    }
    val handleShowInDownloads: () -> Unit = {
        if (!FileExporter.openDownloadsFolder(context)) {
            Toast.makeText(context, "Saved in Downloads/KiteTorrent", Toast.LENGTH_SHORT).show()
        }
    }
    val handleExport: (String, String) -> Unit = { id, path ->
        val started = FileExporter.startExport(context, id, path) { res ->
            scope.launch(Dispatchers.Main) {
                val msg = if (res.isSuccess) {
                    "Saved to Downloads/KiteTorrent"
                } else {
                    "Save failed: ${res.exceptionOrNull()?.message}"
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
        if (started) {
            Toast.makeText(context, "Saving to Downloads/KiteTorrent…", Toast.LENGTH_SHORT).show()
        }
    }

    val toggleQuickTheme: () -> Unit = {
        val next = if (p.isDark) ThemeMode.LIGHT else ThemeMode.DARK
        AppSettings.update(context) { it.copy(themeMode = next) }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .safeDrawingPadding()
    ) {
        val isWide = maxWidth >= 720.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (isWide) {
                NavigationRail(
                    windowInsets = WindowInsets(0),
                    containerColor = p.surfaceLow
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 14.dp, bottom = 14.dp)
                            .height(36.dp)
                            .width(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(p.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        KiteHeaderMark(color = p.onPrimaryContainer, size = 20.dp)
                    }
                    AppTab.entries.forEach { tab ->
                        val active = currentTab == tab
                        NavigationRailItem(
                            selected = active,
                            onClick = { currentTab = tab },
                            icon = { TabIcon(tab, if (active) p.onPrimaryContainer else p.textSecondary) },
                            label = { Text(tab.label, maxLines = 1) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = p.onPrimaryContainer,
                                selectedTextColor = p.textPrimary,
                                indicatorColor = p.primaryContainer,
                                unselectedTextColor = p.textSecondary
                            )
                        )
                    }
                }
            }

            Scaffold(
                contentWindowInsets = WindowInsets(0),
                containerColor = p.background,
                topBar = {
                    Column {
                        TopAppBar(
                            windowInsets = WindowInsets(0),
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = p.background,
                                titleContentColor = p.textPrimary
                            ),
                            title = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (!isWide) {
                                        Box(
                                            modifier = Modifier
                                                .height(36.dp)
                                                .width(36.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(p.primaryContainer),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            KiteHeaderMark(color = p.onPrimaryContainer, size = 20.dp)
                                        }
                                        Spacer(modifier = Modifier.width(10.dp))
                                    }
                                    Text(
                                        text = when (currentTab) {
                                            AppTab.DOWNLOADS -> "KiteTorrent"
                                            AppTab.LIBRARY -> "Library"
                                            AppTab.SETTINGS -> "Settings"
                                        },
                                        style = MaterialTheme.typography.headlineMedium
                                    )
                                }
                            },
                            actions = {
                                if (currentTab == AppTab.DOWNLOADS && snapshots.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            inspectorMode = if (inspectorMode == InspectorMode.HIDDEN) {
                                                InspectorMode.SPLIT
                                            } else {
                                                InspectorMode.HIDDEN
                                            }
                                        }
                                    ) {
                                        StatsPanelGlyph(
                                            color = if (inspectorMode == InspectorMode.HIDDEN) p.textSecondary else p.primary,
                                            size = 20.dp
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            TorrentForegroundService.sendAction(
                                                context,
                                                Intent(context, TorrentForegroundService::class.java).apply {
                                                    action = TorrentForegroundService.ACTION_PAUSE_ALL
                                                }
                                            )
                                        }
                                    ) {
                                        PauseIcon(color = p.textSecondary, size = 18.dp)
                                    }
                                    IconButton(
                                        onClick = {
                                            TorrentForegroundService.sendAction(
                                                context,
                                                Intent(context, TorrentForegroundService::class.java).apply {
                                                    action = TorrentForegroundService.ACTION_RESUME_ALL
                                                }
                                            )
                                        }
                                    ) {
                                        PlayIcon(color = p.primary, size = 18.dp)
                                    }
                                }
                                IconButton(onClick = toggleQuickTheme) {
                                    if (p.isDark) {
                                        SunIcon(color = p.textSecondary, size = 20.dp)
                                    } else {
                                        MoonIcon(color = p.textSecondary, size = 20.dp)
                                    }
                                }
                            }
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(p.outline.copy(alpha = 0.25f))
                        )
                    }
                },
                bottomBar = {
                    if (!isWide) {
                        Column {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(p.outline.copy(alpha = 0.30f))
                            )
                            NavigationBar(
                                windowInsets = WindowInsets(0),
                                containerColor = p.surfaceLow,
                                tonalElevation = 0.dp
                            ) {
                                AppTab.entries.forEach { tab ->
                                    val active = currentTab == tab
                                    NavigationBarItem(
                                        selected = active,
                                        onClick = { currentTab = tab },
                                        icon = { TabIcon(tab, if (active) p.onPrimaryContainer else p.textSecondary) },
                                        label = {
                                            Text(
                                                tab.label,
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = p.onPrimaryContainer,
                                            selectedTextColor = p.textPrimary,
                                            indicatorColor = p.primaryContainer,
                                            unselectedTextColor = p.textSecondary
                                        )
                                    )
                                }
                            }
                        }
                    }
                },
                floatingActionButton = {
                    if (currentTab == AppTab.DOWNLOADS) {
                        FloatingActionButton(
                            onClick = { showAddSheet = true },
                            containerColor = p.primary,
                            contentColor = p.onPrimary,
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Add torrent")
                        }
                    }
                }
            ) { padding ->
                Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                    if (lastError != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = p.errorContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = cleanErrorCopy(lastError ?: ""),
                                    color = p.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { TorrentForegroundService.clearError() }) {
                                    Text("Dismiss", color = p.error)
                                }
                            }
                        }
                    }

                    when (currentTab) {
                        AppTab.SETTINGS -> {
                            SettingsScreen(
                                settings = settings,
                                batteryHealthy = batteryHealthy,
                                onOpenDownloadsFolder = handleShowInDownloads,
                                onUpdateLimits = { dl, ul ->
                                    AppSettings.update(context) {
                                        it.copy(downloadLimitMbps = dl, uploadLimitMbps = ul)
                                    }
                                    TorrentForegroundService.sendLimitsUpdateIfRunning(context)
                                    Toast.makeText(
                                        context,
                                        "Limits: ↓ ${AppSettings.formatLimit(dl)} · ↑ ${AppSettings.formatLimit(ul)}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                onUpdate = { AppSettings.update(context, it) }
                            )
                        }

                        AppTab.LIBRARY -> {
                            LibraryScreen(
                                items = completedItems,
                                exports = exports,
                                onOpen = handleOpen,
                                onShare = handleShare,
                                onShowInDownloads = handleShowInDownloads,
                                onSave = { item, path -> handleExport(item.id, path) },
                                onRemove = { pendingRemove = it }
                            )
                        }

                        AppTab.DOWNLOADS -> {
                            if (snapshots.isEmpty()) {
                                EmptyFirstRunView(
                                    onPasteMagnet = { showAddSheet = true },
                                    onImportFile = {
                                        torrentFilePicker.launch(
                                            arrayOf("application/x-bittorrent", "application/octet-stream", "*/*")
                                        )
                                    }
                                )
                            } else {
                                // Exact Stitch Search + inline Sort pill bar
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 10.dp)
                                        .height(48.dp),
                                    shape = RoundedCornerShape(999.dp),
                                    color = p.surfaceSubtle
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        SearchGlyph(color = p.textSecondary, size = 18.dp)
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Box(modifier = Modifier.weight(1f)) {
                                            if (searchQuery.isEmpty()) {
                                                Text(
                                                    "Search downloads...",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = p.textSecondary
                                                )
                                            }
                                            BasicTextField(
                                                value = searchQuery,
                                                onValueChange = { searchQuery = it },
                                                singleLine = true,
                                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.textPrimary),
                                                cursorBrush = SolidColor(p.primary),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Surface(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .clickable {
                                                    val all = SortOrder.entries
                                                    sortOrder = all[(all.indexOf(sortOrder) + 1) % all.size]
                                                },
                                            shape = RoundedCornerShape(999.dp),
                                            color = Color.Transparent
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                SortGlyph(color = p.textSecondary, size = 16.dp)
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    sortOrder.label,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = p.textSecondary
                                                )
                                            }
                                        }
                                    }
                                }

                                // Summary bar: Active transfers [N]  |  total MB/s
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "Active transfers",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = p.textSecondary
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(p.primaryContainer)
                                                .padding(horizontal = 9.dp, vertical = 3.dp)
                                        ) {
                                            Text(
                                                "$activeCount",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                                color = p.onPrimaryContainer
                                            )
                                        }
                                    }
                                    Text(
                                        "${FileExporter.formatSpeed(totalDownBps)} total",
                                        style = KiteFonts.MonoSm,
                                        color = p.primary
                                    )
                                }

                                if (isWide) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 16.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        if (inspectorMode != InspectorMode.EXPANDED) {
                                            LazyColumn(
                                                modifier = Modifier
                                                    .weight(if (inspectorMode == InspectorMode.HIDDEN) 1f else 0.44f)
                                                    .fillMaxHeight(),
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                items(downloadItems, key = { it.id }) { item ->
                                                    DownloadCard(
                                                        item = item,
                                                        selected = inspectorMode != InspectorMode.HIDDEN && item.id == selectedId,
                                                        exportState = exports[item.id],
                                                        onClick = {
                                                            selectedId = item.id
                                                            if (inspectorMode == InspectorMode.HIDDEN) {
                                                                inspectorMode = InspectorMode.SPLIT
                                                            }
                                                            sendLoadFiles(item.id)
                                                        },
                                                        onTogglePauseResume = {
                                                            if (item.state is TorrentState.Paused || item.state is TorrentState.Error) {
                                                                sendResume(item.id)
                                                            } else {
                                                                sendPause(item.id)
                                                            }
                                                        },
                                                        onRemove = { pendingRemove = item }
                                                    )
                                                }
                                                item { Spacer(modifier = Modifier.height(80.dp)) }
                                            }
                                        }
                                        if (inspectorMode != InspectorMode.HIDDEN) {
                                            InspectorPane(
                                                item = selectedItem,
                                                exportState = selectedItem?.let { exports[it.id] },
                                                speedHistory = speedHistory,
                                                files = selectedItem?.let { fileLists[it.id] }.orEmpty(),
                                                expanded = inspectorMode == InspectorMode.EXPANDED,
                                                onToggleExpand = {
                                                    inspectorMode = if (inspectorMode == InspectorMode.EXPANDED) {
                                                        InspectorMode.SPLIT
                                                    } else {
                                                        InspectorMode.EXPANDED
                                                    }
                                                },
                                                onClose = { inspectorMode = InspectorMode.HIDDEN },
                                                onPause = { selectedItem?.let { sendPause(it.id) } },
                                                onResume = { selectedItem?.let { sendResume(it.id) } },
                                                onOpen = handleOpen,
                                                onShare = handleShare,
                                                onExport = { path -> selectedItem?.let { handleExport(it.id, path) } },
                                                onLoadFiles = { selectedItem?.let { sendLoadFiles(it.id) } },
                                                onRemove = { pendingRemove = selectedItem },
                                                modifier = Modifier
                                                    .weight(if (inspectorMode == InspectorMode.EXPANDED) 1f else 0.56f)
                                                    .fillMaxHeight()
                                            )
                                        }
                                    }
                                } else {
                                    LazyColumn(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 16.dp, vertical = 6.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        items(downloadItems, key = { it.id }) { item ->
                                            DownloadCard(
                                                item = item,
                                                selected = false,
                                                exportState = exports[item.id],
                                                onClick = {
                                                    selectedId = item.id
                                                    inspectorMode = InspectorMode.SPLIT
                                                    sendLoadFiles(item.id)
                                                },
                                                onTogglePauseResume = {
                                                    if (item.state is TorrentState.Paused || item.state is TorrentState.Error) {
                                                        sendResume(item.id)
                                                    } else {
                                                        sendPause(item.id)
                                                    }
                                                },
                                                onRemove = { pendingRemove = item }
                                            )
                                        }
                                        if (selectedItem != null && inspectorMode != InspectorMode.HIDDEN) {
                                            item {
                                                InspectorPane(
                                                    item = selectedItem,
                                                    exportState = exports[selectedItem.id],
                                                    speedHistory = speedHistory,
                                                    files = fileLists[selectedItem.id].orEmpty(),
                                                    expanded = false,
                                                    onToggleExpand = null,
                                                    onClose = { inspectorMode = InspectorMode.HIDDEN },
                                                    onPause = { sendPause(selectedItem.id) },
                                                    onResume = { sendResume(selectedItem.id) },
                                                    onOpen = handleOpen,
                                                    onShare = handleShare,
                                                    onExport = { path -> handleExport(selectedItem.id, path) },
                                                    onLoadFiles = { sendLoadFiles(selectedItem.id) },
                                                    onRemove = { pendingRemove = selectedItem },
                                                    scrollable = false
                                                )
                                            }
                                        }
                                        item { Spacer(modifier = Modifier.height(84.dp)) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        AddTorrentSheet(
            magnetInput = magnetInput,
            onMagnetChange = { magnetInput = it },
            onPasteClipboard = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clipData = cm?.primaryClip
                val clip = if (clipData != null && clipData.itemCount > 0) {
                    clipData.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                } else {
                    null
                }
                if (!clip.isNullOrEmpty()) magnetInput = clip
                else Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
            },
            onImportFile = {
                showAddSheet = false
                torrentFilePicker.launch(
                    arrayOf("application/x-bittorrent", "application/octet-stream", "*/*")
                )
            },
            onStartMagnet = {
                val trimmed = magnetInput.trim()
                if (trimmed.isNotEmpty()) {
                    TorrentForegroundService.sendAction(
                        context,
                        Intent(context, TorrentForegroundService::class.java).apply {
                            action = TorrentForegroundService.ACTION_ADD_MAGNET
                            putExtra(TorrentForegroundService.EXTRA_MAGNET_URI, trimmed)
                        }
                    )
                }
                magnetInput = ""
                showAddSheet = false
            },
            onDismiss = { showAddSheet = false }
        )
    }

    pendingExternal?.let { incoming ->
        val label = when (incoming) {
            is PendingExternalDownload.Magnet ->
                runCatching {
                    val query = incoming.uri.substringAfter('?', "")
                    Uri.parse("https://local/?$query").getQueryParameter("dn")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: incoming.uri.take(120)
            is PendingExternalDownload.TorrentUri ->
                incoming.uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "Selected .torrent file"
        }
        AlertDialog(
            containerColor = p.surface,
            onDismissRequest = { MainActivity.pendingExternalIntent.value = null },
            title = { Text("Start external download?", color = p.textPrimary) },
            text = {
                Text(
                    label,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    color = p.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        MainActivity.pendingExternalIntent.value = null
                        when (incoming) {
                            is PendingExternalDownload.Magnet -> {
                                TorrentForegroundService.sendAction(
                                    context,
                                    Intent(context, TorrentForegroundService::class.java).apply {
                                        action = TorrentForegroundService.ACTION_ADD_MAGNET
                                        putExtra(TorrentForegroundService.EXTRA_MAGNET_URI, incoming.uri)
                                    }
                                )
                            }
                            is PendingExternalDownload.TorrentUri -> {
                                scope.launch { importTorrentUri(context, incoming.uri) }
                            }
                        }
                    }
                ) { Text("Download") }
            },
            dismissButton = {
                TextButton(onClick = { MainActivity.pendingExternalIntent.value = null }) {
                    Text("Cancel", color = p.textPrimary)
                }
            }
        )
    }

    pendingRemove?.let { target ->
        AlertDialog(
            containerColor = p.surface,
            onDismissRequest = { pendingRemove = null },
            title = { Text("Remove transfer?", color = p.textPrimary) },
            text = { Text(target.name, maxLines = 2, overflow = TextOverflow.Ellipsis, color = p.textSecondary) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = p.error, contentColor = Color.White),
                    onClick = {
                        TorrentForegroundService.sendAction(
                            context,
                            Intent(context, TorrentForegroundService::class.java).apply {
                                action = TorrentForegroundService.ACTION_REMOVE
                                putExtra(TorrentForegroundService.EXTRA_TORRENT_ID, target.id)
                                putExtra(TorrentForegroundService.EXTRA_DELETE_FILES, true)
                            }
                        )
                        pendingRemove = null
                    }
                ) { Text("Delete file") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        TorrentForegroundService.sendAction(
                            context,
                            Intent(context, TorrentForegroundService::class.java).apply {
                                action = TorrentForegroundService.ACTION_REMOVE
                                putExtra(TorrentForegroundService.EXTRA_TORRENT_ID, target.id)
                                putExtra(TorrentForegroundService.EXTRA_DELETE_FILES, false)
                            }
                        )
                        pendingRemove = null
                    }
                ) { Text("Keep file", color = p.textPrimary) }
            }
        )
    }
}

@Composable
private fun TabIcon(tab: AppTab, color: Color) {
    when (tab) {
        AppTab.DOWNLOADS -> DownloadArrowIcon(color = color, size = 20.dp)
        AppTab.LIBRARY -> FolderIcon(color = color, size = 20.dp)
        AppTab.SETTINGS -> Icon(Icons.Rounded.Settings, contentDescription = tab.label, tint = color)
    }
}

private fun cleanErrorCopy(raw: String): String {
    val afterDetail = raw.substringAfter("detail=", raw).removeSuffix(")").trim()
    return when {
        afterDetail.contains("allow_overwrite", ignoreCase = true) ->
            "That file already exists. Resume it from Downloads instead."
        afterDetail.contains("permission denied", ignoreCase = true) || afterDetail.contains("code 13", ignoreCase = true) ->
            "Android blocked access to that folder. Downloads stay safely inside Downloads/KiteTorrent."
        afterDetail.contains("No space", ignoreCase = true) ->
            "Storage is full. Free up space and resume."
        else -> afterDetail
    }
}

private const val MAX_TORRENT_INTENT_BYTES = 512 * 1024

private suspend fun importTorrentUri(context: Context, uri: Uri) {
    val result = withContext(Dispatchers.IO) {
        runCatching {
            require(uri.scheme.equals("content", ignoreCase = true)) {
                "Only content:// .torrent files are supported"
            }
            val stream = context.contentResolver.openInputStream(uri)
                ?: error("Unable to open file")
            stream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    require(total <= MAX_TORRENT_INTENT_BYTES) {
                        "File too large (>512 KB) to be a standard .torrent file"
                    }
                    out.write(buf, 0, read)
                }
                val data = out.toByteArray()
                require(data.isNotEmpty()) { "Selected file is empty" }
                data
            }
        }
    }
    result.onSuccess { bytes ->
        TorrentForegroundService.sendAction(
            context,
            Intent(context, TorrentForegroundService::class.java).apply {
                action = TorrentForegroundService.ACTION_ADD_TORRENT_BYTES
                putExtra(TorrentForegroundService.EXTRA_TORRENT_BYTES, bytes)
            }
        )
    }.onFailure { err ->
        withContext(Dispatchers.Main) {
            Toast.makeText(
                context,
                err.message ?: "Unable to read .torrent file",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
}
