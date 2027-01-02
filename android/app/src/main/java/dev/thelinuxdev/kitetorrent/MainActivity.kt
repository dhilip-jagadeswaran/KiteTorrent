package dev.thelinuxdev.kitetorrent

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import dev.thelinuxdev.kitetorrent.data.AppSettings
import dev.thelinuxdev.kitetorrent.data.FileExporter
import dev.thelinuxdev.kitetorrent.data.ThemeMode
import dev.thelinuxdev.kitetorrent.service.Imports
import dev.thelinuxdev.kitetorrent.service.Transfers
import dev.thelinuxdev.kitetorrent.service.isActive
import dev.thelinuxdev.kitetorrent.service.isFinished
import dev.thelinuxdev.kitetorrent.service.userMessage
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
import dev.thelinuxdev.kitetorrent.ui.a11y
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.kitetorrent_core.TorrentSnapshot
import uniffi.kitetorrent_core.inspectMagnet

private enum class AppTab(val label: String) {
    DOWNLOADS("Downloads"),
    LIBRARY("Library"),
    SETTINGS("Settings")
}

private enum class SortOrder(val label: String) {
    ACTIVE("Active first"),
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
        Transfers.init(this)
        // A recreated Activity gets the original intent again; handle it only once.
        if (savedInstanceState == null) {
            requestNotificationsIfNeeded()
            handleIncomingIntent(intent)
        }

        setContent {
            val settings by AppSettings.state.collectAsState()
            KiteTorrentTheme(mode = settings.themeMode, useDeviceFont = settings.useDeviceFont) {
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

    override fun onStart() {
        super.onStart()
        Transfers.uiVisible = true
        Transfers.hydrate(this)
    }

    override fun onStop() {
        Transfers.uiVisible = false
        super.onStop()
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
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        intent.data?.let { Imports.open(this, it) }
    }
}

private val TORRENT_TYPES = arrayOf("application/x-bittorrent", "application/octet-stream", "*/*")
private const val MAX_INPUT_CHARS = 32 * 1024

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KiteTorrentApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = KiteTheme.palette

    val snapshots by Transfers.snapshots.collectAsState()
    val queue by Transfers.queue.collectAsState()
    val speedHistory by Transfers.speedHistory.collectAsState()
    val exports by FileExporter.exports.collectAsState()
    val fileLists by Transfers.fileLists.collectAsState()
    val settings by AppSettings.state.collectAsState()
    val lastError by Transfers.message.collectAsState()
    val pendingExternal by Imports.pending.collectAsState()

    var currentTab by rememberSaveable { mutableStateOf(AppTab.DOWNLOADS) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortOrder by rememberSaveable { mutableStateOf(SortOrder.ACTIVE) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var inspectorMode by rememberSaveable { mutableStateOf(InspectorMode.HIDDEN) }
    var showAddSheet by rememberSaveable { mutableStateOf(false) }
    var pendingRemoveId by rememberSaveable { mutableStateOf<String?>(null) }
    var magnetInput by rememberSaveable { mutableStateOf("") }
    var magnetError by rememberSaveable { mutableStateOf<String?>(null) }

    val torrentFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) Imports.open(context, uri)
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

    val downloadItems = remember(snapshots, searchQuery, sortOrder, queue.wanted) {
        val filtered = if (searchQuery.isBlank()) snapshots else {
            snapshots.filter { it.name.contains(searchQuery.trim(), ignoreCase = true) }
        }
        when (sortOrder) {
            // Grouped by status so cards don't jump around as speeds change.
            SortOrder.ACTIVE -> filtered.sortedBy {
                when {
                    it.id in queue.wanted -> 0
                    it.state.isFinished -> 2
                    else -> 1
                }
            }
            SortOrder.PROGRESS -> filtered.sortedByDescending {
                if (it.totalBytes > 0uL) it.downloadedBytes.toFloat() / it.totalBytes.toFloat() else 0f
            }
            SortOrder.NAME -> filtered.sortedBy { it.name.lowercase() }
            SortOrder.SIZE -> filtered.sortedByDescending { it.totalBytes }
        }
    }

    val completedItems = remember(snapshots) { snapshots.filter { it.state.isFinished } }

    LaunchedEffect(downloadItems) {
        if (snapshots.isNotEmpty() && (selectedId == null || downloadItems.none { it.id == selectedId })) {
            selectedId = downloadItems.firstOrNull()?.id
        }
    }

    val selectedItem = downloadItems.firstOrNull { it.id == selectedId }
    val activeCount = snapshots.count { it.state.isActive }
    val totalDownBps = snapshots.sumOf { it.downloadBps }

    // Reload when metadata arrives, a check ends, or the transfer finishes.
    val inspected = selectedItem?.takeIf { inspectorMode != InspectorMode.HIDDEN && currentTab == AppTab.DOWNLOADS }
    LaunchedEffect(inspected?.id, inspected?.fileCount, inspected?.checking, inspected?.state?.isFinished) {
        if (inspected != null && inspected.pendingMagnet == null) Transfers.loadFiles(inspected.id)
    }

    val inspecting = inspected != null
    BackHandler(enabled = currentTab != AppTab.DOWNLOADS || inspecting || (snapshots.isNotEmpty() && searchQuery.isNotEmpty())) {
        when {
            currentTab != AppTab.DOWNLOADS -> currentTab = AppTab.DOWNLOADS
            inspecting -> inspectorMode = InspectorMode.HIDDEN
            else -> searchQuery = ""
        }
    }

    val toast: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    val toggle: (TorrentSnapshot) -> Unit = { item ->
        if (item.id in queue.wanted) Transfers.pause(item.id) else Transfers.resume(item.id)
    }
    val inspect: (TorrentSnapshot) -> Unit = { item ->
        selectedId = item.id
        if (inspectorMode == InspectorMode.HIDDEN) inspectorMode = InspectorMode.SPLIT
    }
    val handleOpen: (String) -> Unit = { path ->
        val file = File(path)
        when {
            !FileExporter.fileExists(context, file) -> toast("This file is missing from storage")
            !FileExporter.openWithExternalApp(context, file) -> toast("No app can open this file type")
        }
    }
    val handleShare: (TorrentSnapshot) -> Unit = { item ->
        scope.launch {
            val files = Transfers.files(item.id).filter { it.selected }.map { File(it.absolutePath) }
            when {
                !FileExporter.shareFiles(context, files) -> toast("Unable to share these files")
                files.size > 100 -> toast("Sharing the first 100 files. Use Save for the rest.")
            }
        }
    }
    val handleShowInDownloads: () -> Unit = {
        if (!FileExporter.openDownloadsFolder(context)) toast("Saved copies are in Downloads/KiteTorrent")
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
                                        modifier = Modifier.a11y("Toggle details"),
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
                                    IconButton(onClick = { Transfers.pauseAll() }, modifier = Modifier.a11y("Pause all")) {
                                        PauseIcon(color = p.textSecondary, size = 18.dp)
                                    }
                                    IconButton(onClick = { Transfers.resumeAll() }, modifier = Modifier.a11y("Resume all")) {
                                        PlayIcon(color = p.primary, size = 18.dp)
                                    }
                                }
                                IconButton(onClick = toggleQuickTheme, modifier = Modifier.a11y("Switch theme")) {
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
                                    text = lastError ?: "",
                                    color = p.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { Transfers.showMessage(null) }) {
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
                                    Transfers.settingsChanged()
                                    Toast.makeText(
                                        context,
                                        "Limits: ↓ ${AppSettings.formatLimit(dl)} · ↑ ${AppSettings.formatLimit(ul)}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                onUpdate = {
                                    AppSettings.update(context, it)
                                    Transfers.settingsChanged()
                                }
                            )
                        }

                        AppTab.LIBRARY -> {
                            LibraryScreen(
                                items = completedItems,
                                exports = exports,
                                onOpen = { item ->
                                    val path = item.primaryFilePath
                                    if (item.fileCount > 1u || path == null) {
                                        searchQuery = ""
                                        currentTab = AppTab.DOWNLOADS
                                        inspect(item)
                                    } else {
                                        handleOpen(path)
                                    }
                                },
                                onShare = handleShare,
                                onShowInDownloads = handleShowInDownloads,
                                onSave = { Transfers.export(it.id) },
                                onRemove = { pendingRemoveId = it.id }
                            )
                        }

                        AppTab.DOWNLOADS -> {
                            if (snapshots.isEmpty()) {
                                EmptyFirstRunView(
                                    onPasteMagnet = { showAddSheet = true },
                                    onImportFile = { torrentFilePicker.launch(TORRENT_TYPES) }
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
                                                modifier = Modifier.fillMaxWidth().a11y("Search downloads")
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

                                val card: @Composable (TorrentSnapshot) -> Unit = { item ->
                                    DownloadCard(
                                        item = item,
                                        selected = isWide && inspectorMode != InspectorMode.HIDDEN && item.id == selectedId,
                                        exportState = exports[item.id],
                                        wanted = item.id in queue.wanted,
                                        statusLabel = queue.labels[item.id],
                                        onClick = { inspect(item) },
                                        onTogglePauseResume = { toggle(item) },
                                        onRemove = { pendingRemoveId = item.id }
                                    )
                                }
                                val inspector: @Composable (Modifier) -> Unit = { modifier ->
                                    val id = selectedItem?.id
                                    InspectorPane(
                                        item = selectedItem,
                                        exportState = id?.let { exports[it] },
                                        speedHistory = id?.let { speedHistory[it] }.orEmpty(),
                                        files = id?.let { fileLists[it] }.orEmpty(),
                                        wanted = id in queue.wanted,
                                        statusLabel = id?.let { queue.labels[it] },
                                        expanded = isWide && inspectorMode == InspectorMode.EXPANDED,
                                        onToggleExpand = if (!isWide) null else {
                                            {
                                                inspectorMode = if (inspectorMode == InspectorMode.EXPANDED) {
                                                    InspectorMode.SPLIT
                                                } else {
                                                    InspectorMode.EXPANDED
                                                }
                                            }
                                        },
                                        onClose = { inspectorMode = InspectorMode.HIDDEN },
                                        onPause = { id?.let { Transfers.pause(it) } },
                                        onResume = { id?.let { Transfers.resume(it) } },
                                        onOpen = handleOpen,
                                        onShare = { selectedItem?.let(handleShare) },
                                        onExport = { id?.let { Transfers.export(it) } },
                                        onLoadFiles = { id?.let { Transfers.loadFiles(it) } },
                                        onSelectFiles = { picked -> id?.let { Transfers.selectFiles(it, picked) } },
                                        onRemove = { pendingRemoveId = id },
                                        modifier = modifier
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
                                                items(downloadItems, key = { it.id }) { card(it) }
                                                item { Spacer(modifier = Modifier.height(80.dp)) }
                                            }
                                        }
                                        if (inspectorMode != InspectorMode.HIDDEN) {
                                            inspector(
                                                Modifier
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
                                        items(downloadItems, key = { it.id }) { card(it) }
                                        item { Spacer(modifier = Modifier.height(84.dp)) }
                                    }
                                    if (selectedItem != null && inspectorMode != InspectorMode.HIDDEN) {
                                        ModalBottomSheet(
                                            onDismissRequest = { inspectorMode = InspectorMode.HIDDEN },
                                            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                                            modifier = Modifier.statusBarsPadding(),
                                            containerColor = p.surface,
                                            dragHandle = null
                                        ) {
                                            inspector(Modifier)
                                        }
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
        val setInput: (String) -> Unit = {
            if (it.length > MAX_INPUT_CHARS) {
                magnetError = "That text is too long to be a magnet link"
            } else {
                magnetInput = it
                magnetError = null
            }
        }
        AddTorrentSheet(
            magnetInput = magnetInput,
            error = magnetError,
            onMagnetChange = setInput,
            onPasteClipboard = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clipItem = runCatching { cm?.primaryClip }.getOrNull()
                    ?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                val clipUri = clipItem?.uri
                val text = clipItem?.text?.toString()?.trim()
                when {
                    !text.isNullOrEmpty() -> setInput(text)
                    clipUri == null -> magnetError = "Clipboard is empty"
                    clipUri.scheme.equals("magnet", ignoreCase = true) -> setInput(clipUri.toString())
                    clipUri.scheme.equals("content", ignoreCase = true) -> {
                        showAddSheet = false
                        Imports.open(context, clipUri)
                    }
                    else -> setInput(clipUri.toString())
                }
            },
            onImportFile = {
                showAddSheet = false
                torrentFilePicker.launch(TORRENT_TYPES)
            },
            onStartMagnet = {
                val input = magnetInput
                scope.launch {
                    val result = withContext(Dispatchers.Default) { runCatching { inspectMagnet(input) } }
                    val preview = result.getOrNull()
                    when {
                        preview == null -> magnetError = result.exceptionOrNull()?.userMessage("Invalid magnet link")
                        Transfers.snapshots.value.any { it.id == preview.id } ->
                            magnetError = "This torrent is already in your downloads"
                        else -> {
                            Transfers.addMagnet(preview.magnetUri ?: input)
                            magnetInput = ""
                            magnetError = null
                            showAddSheet = false
                        }
                    }
                }
            },
            onDismiss = {
                showAddSheet = false
                magnetError = null
            }
        )
    }

    pendingExternal?.let { incoming ->
        val preview = incoming.preview
        AlertDialog(
            containerColor = p.surface,
            onDismissRequest = { Imports.clear() },
            title = { Text("Start download?", color = p.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(preview.name, maxLines = 3, overflow = TextOverflow.Ellipsis, color = p.textPrimary)
                    val size = preview.totalBytes
                    val count = preview.fileCount
                    Text(
                        if (size != null && count != null) {
                            "${FileExporter.formatBytes(size)} · $count ${if (count == 1u) "file" else "files"}" +
                                if (preview.isPrivate) " · Private torrent" else ""
                        } else {
                            "Magnet link. Its name comes from the link, and its size is known once peers respond."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = p.textSecondary
                    )
                    Text("Info hash ${preview.id}", style = KiteFonts.MonoSm, color = p.textSecondary)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        Imports.clear()
                        incoming.start()
                        currentTab = AppTab.DOWNLOADS
                    }
                ) { Text("Download") }
            },
            dismissButton = {
                TextButton(onClick = { Imports.clear() }) {
                    Text("Cancel", color = p.textPrimary)
                }
            }
        )
    }

    snapshots.firstOrNull { it.id == pendingRemoveId }?.let { target ->
        val done = target.state.isFinished
        val saved = remember(target.id, exports[target.id]) { FileExporter.hasAutoSaved(context, target.id) }
        AlertDialog(
            containerColor = p.surface,
            onDismissRequest = { pendingRemoveId = null },
            title = { Text("Remove transfer?", color = p.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(target.name, maxLines = 2, overflow = TextOverflow.Ellipsis, color = p.textPrimary)
                    Text(
                        when {
                            target.pendingMagnet != null -> "This magnet link will be removed."
                            done && saved -> "This deletes the copy KiteTorrent keeps. The copy saved in Downloads/KiteTorrent stays."
                            done -> "These files haven't been saved to Downloads. Deleting removes them for good."
                            else -> "This deletes the partly downloaded data."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = p.textSecondary
                    )
                    if (done && !saved) {
                        TextButton(onClick = {
                            Transfers.saveAndRemove(target.id)
                            pendingRemoveId = null
                        }) { Text("Save to Downloads, then remove") }
                    }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = p.error, contentColor = Color.White),
                    onClick = {
                        Transfers.remove(target.id)
                        pendingRemoveId = null
                    }
                ) { Text(if ((done && saved) || target.pendingMagnet != null) "Remove" else "Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoveId = null }) { Text("Cancel", color = p.textPrimary) }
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
