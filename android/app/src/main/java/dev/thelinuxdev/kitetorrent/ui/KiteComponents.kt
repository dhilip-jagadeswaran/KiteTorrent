package dev.thelinuxdev.kitetorrent.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.provider.Settings
import dev.thelinuxdev.kitetorrent.R
import dev.thelinuxdev.kitetorrent.data.AppSettings
import dev.thelinuxdev.kitetorrent.data.ExportState
import dev.thelinuxdev.kitetorrent.data.FileExporter
import dev.thelinuxdev.kitetorrent.data.KiteSettings
import dev.thelinuxdev.kitetorrent.data.ThemeMode
import dev.thelinuxdev.kitetorrent.data.TransportPreference
import kotlin.math.roundToInt
import uniffi.kitetorrent_core.TorrentFile
import uniffi.kitetorrent_core.TorrentSnapshot
import uniffi.kitetorrent_core.TorrentState

enum class FileCategory(val title: String) {
    VIDEOS("Videos"),
    ARCHIVES("Archives"),
    DOCUMENTS("Documents"),
    OTHER("Other")
}

fun categorizeFile(name: String): FileCategory {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "mp4", "mkv", "avi", "mov", "webm", "m4v" -> FileCategory.VIDEOS
        "iso", "zip", "tar", "gz", "xz", "7z", "rar", "img" -> FileCategory.ARCHIVES
        "pdf", "epub", "doc", "docx", "txt", "md", "csv" -> FileCategory.DOCUMENTS
        else -> FileCategory.OTHER
    }
}

private fun fileBadgeLabel(name: String): String {
    val ext = name.substringAfterLast('.', "").uppercase()
    return when {
        ext.isEmpty() || ext.length > 4 -> "FILE"
        else -> ext
    }
}

/** Exact Stitch file-type badge (`ISO` primary, `MP4`/`MKV` tertiary, `ZIP` secondary, `PDF` primary). */
@Composable
fun FileTypeBadge(name: String, size: Dp = 44.dp) {
    val p = KiteTheme.palette
    val ext = name.substringAfterLast('.', "").uppercase()
    val cat = categorizeFile(name)
    val (bg, fg) = when {
        cat == FileCategory.VIDEOS -> p.tertiaryContainer to p.onTertiaryContainer
        ext == "ZIP" || ext == "7Z" || ext == "RAR" -> p.secondaryContainer to p.onSecondaryContainer
        cat == FileCategory.ARCHIVES || cat == FileCategory.DOCUMENTS -> p.primaryContainer to p.onPrimaryContainer
        else -> p.secondaryContainer to p.onSecondaryContainer
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = fileBadgeLabel(name),
            style = KiteFonts.MonoSm,
            fontWeight = if (ext == "PDF") FontWeight.SemiBold else FontWeight.Medium,
            color = fg
        )
    }
}

@Composable
fun PillProgressBar(
    progress: Float,
    color: Color,
    trackColor: Color = KiteTheme.palette.surfaceHighest,
    height: Dp = 8.dp,
    modifier: Modifier = Modifier
) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 320),
        label = "pill_progress"
    )
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(999.dp))
    ) {
        val r = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(color = trackColor, cornerRadius = r)
        if (animated > 0f) {
            drawRoundRect(
                color = color,
                size = Size(size.width * animated, size.height),
                cornerRadius = r
            )
        }
    }
}

@Composable
fun ThroughputSparkline(
    samples: List<ULong>,
    modifier: Modifier = Modifier
) {
    val p = KiteTheme.palette
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val grid = p.outline.copy(alpha = 0.35f)
        drawLine(grid, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), 1.dp.toPx())
        drawLine(grid, Offset(0f, h - 1f), Offset(w, h - 1f), 1.dp.toPx())
        if (samples.size < 2) return@Canvas
        val maxVal = (samples.maxOrNull() ?: 1uL).coerceAtLeast(1024uL).toFloat()
        val stepX = w / (samples.size - 1).coerceAtLeast(1)
        val line = Path()
        val fill = Path()
        samples.forEachIndexed { i, v ->
            val x = i * stepX
            val norm = (v.toFloat() / maxVal).coerceIn(0f, 1f)
            val y = h - (norm * (h - 6.dp.toPx())) - 2.dp.toPx()
            if (i == 0) {
                line.moveTo(x, y); fill.moveTo(x, h); fill.lineTo(x, y)
            } else {
                line.lineTo(x, y); fill.lineTo(x, y)
            }
        }
        fill.lineTo((samples.size - 1) * stepX, h)
        fill.close()
        drawPath(
            fill,
            brush = Brush.verticalGradient(listOf(p.primary.copy(alpha = 0.25f), Color.Transparent))
        )
        drawPath(line, p.primary, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Exact Stitch Downloads transfer card. */
@Composable
fun DownloadCard(
    item: TorrentSnapshot,
    selected: Boolean,
    exportState: ExportState?,
    onClick: () -> Unit,
    onTogglePauseResume: () -> Unit,
    onRemove: () -> Unit
) {
    val p = KiteTheme.palette
    val progress = if (item.totalBytes > 0uL) {
        (item.downloadedBytes.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val pct = (progress * 100).toInt()
    val isDone = item.state is TorrentState.Completed
    val isPausedOrError = item.state is TorrentState.Paused || item.state is TorrentState.Error
    val remaining = if (item.totalBytes > item.downloadedBytes) item.totalBytes - item.downloadedBytes else 0uL

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = p.surface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) p.primary else p.outline.copy(alpha = 0.40f)
        )
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FileTypeBadge(item.name, size = 44.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = p.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val sub = when {
                        exportState?.active == true -> exportState.statusText ?: "Saving…"
                        isDone -> "Completed · Ready in Library"
                        item.state is TorrentState.Paused -> "Paused · $pct% complete"
                        item.state is TorrentState.Error -> "Error · Tap to inspect"
                        item.state is TorrentState.Seeding -> "Seeding · ↑ ${FileExporter.formatSpeed(item.uploadBps)}"
                        item.state is TorrentState.Downloading ->
                            "${FileExporter.formatSpeed(item.downloadBps)} · ${FileExporter.formatEta(remaining, item.downloadBps)} left"
                        else -> "Connecting · ${item.dhtNodes} DHT nodes"
                    }
                    Text(
                        text = sub,
                        style = KiteFonts.MonoSm,
                        color = if (exportState?.active == true) p.success else p.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!isDone) {
                        Surface(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onTogglePauseResume),
                            shape = CircleShape,
                            color = if (isPausedOrError) p.surfaceSubtle else p.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (isPausedOrError) {
                                    PlayIcon(color = p.textPrimary, size = 16.dp)
                                } else {
                                    PauseIcon(color = p.onPrimaryContainer, size = 16.dp)
                                }
                            }
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onRemove),
                        shape = CircleShape,
                        color = p.surfaceSubtle
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = "Remove",
                                tint = p.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PillProgressBar(
                    progress = if (exportState?.active == true) exportState.progress else progress,
                    color = when {
                        isDone || exportState?.active == true -> p.success
                        isPausedOrError -> p.outlineStrong
                        else -> p.primary
                    },
                    height = 8.dp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${FileExporter.formatBytes(item.downloadedBytes)} of ${FileExporter.formatBytes(item.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = p.textSecondary
                    )
                    Text(
                        text = when {
                            exportState?.active == true -> "${(exportState.progress * 100).toInt()}% saved"
                            isDone -> "100% · Done"
                            isPausedOrError -> "Paused"
                            else -> "$pct% · ${item.connectedPeers} peers"
                        },
                        style = KiteFonts.MonoSm,
                        color = p.textSecondary
                    )
                }
            }
        }
    }
}

/** Exact Stitch Empty / First-Run screen. */
@Composable
fun EmptyFirstRunView(
    onPasteMagnet: () -> Unit,
    onImportFile: () -> Unit
) {
    val p = KiteTheme.palette
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 220.dp)
                .fillMaxWidth(0.58f)
                .aspectRatio(4f / 3f),
            shape = RoundedCornerShape(24.dp),
            color = if (p.isDark) p.surfaceContainer else p.surfaceLow,
            border = BorderStroke(1.dp, p.outline.copy(alpha = 0.40f))
        ) {
            Image(
                painter = painterResource(R.drawable.img_empty_downloads),
                contentDescription = "KiteTorrent",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(14.dp)
            )
        }
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = "Fast, private\ndownloads. Zero ads.",
            style = MaterialTheme.typography.headlineLarge,
            color = p.textPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onPasteMagnet,
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = p.primary,
                contentColor = p.onPrimary
            ),
            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().height(48.dp)
        ) {
            LinkGlyph(color = p.onPrimary, size = 18.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Paste magnet link", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(modifier = Modifier.height(12.dp))
        FilledTonalButton(
            onClick = onImportFile,
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = p.secondaryContainer,
                contentColor = p.onSecondaryContainer
            ),
            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().height(48.dp)
        ) {
            UploadFileGlyph(color = p.onSecondaryContainer, size = 18.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Import .torrent file", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(modifier = Modifier.height(24.dp))
        Row(
            modifier = Modifier.widthIn(max = 320.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            FolderIcon(color = p.textSecondary, size = 16.dp)
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Downloads automatically save to Downloads/KiteTorrent",
                style = MaterialTheme.typography.bodySmall,
                color = p.textSecondary,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** Exact Stitch Library (Completed) screen grouped by category. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    items: List<TorrentSnapshot>,
    exports: Map<String, ExportState>,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
    onShowInDownloads: () -> Unit,
    onSave: (TorrentSnapshot, String) -> Unit,
    onRemove: (TorrentSnapshot) -> Unit
) {
    val p = KiteTheme.palette
    if (items.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 220.dp)
                    .fillMaxWidth(0.58f)
                    .aspectRatio(4f / 3f),
                shape = RoundedCornerShape(24.dp),
                color = if (p.isDark) p.surfaceContainer else p.surfaceLow,
                border = BorderStroke(1.dp, p.outline.copy(alpha = 0.40f))
            ) {
                Image(
                    painter = painterResource(R.drawable.img_empty_library),
                    contentDescription = "Empty library",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(14.dp)
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
            Text("No finished files yet", style = MaterialTheme.typography.titleMedium, color = p.textPrimary)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Completed downloads appear here grouped by Videos, Archives, and Documents.",
                style = MaterialTheme.typography.bodySmall,
                color = p.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 300.dp)
            )
        }
        return
    }

    val grouped = items.groupBy { categorizeFile(it.name) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        FileCategory.entries.forEach { cat ->
            val list = grouped[cat].orEmpty()
            if (list.isNotEmpty()) {
                val badgeBg = if (cat == FileCategory.VIDEOS) p.primaryContainer else p.secondaryContainer
                val badgeFg = if (cat == FileCategory.VIDEOS) p.onPrimaryContainer else p.onSecondaryContainer

                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            when (cat) {
                                FileCategory.VIDEOS -> MovieGlyph(color = p.primary, size = 18.dp)
                                FileCategory.ARCHIVES -> ArchiveZipGlyph(color = p.primary, size = 18.dp)
                                FileCategory.DOCUMENTS -> DocumentGlyph(color = p.primary, size = 18.dp)
                                FileCategory.OTHER -> FolderIcon(color = p.primary, size = 18.dp)
                            }
                            Text(
                                text = cat.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = p.textPrimary
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(badgeBg)
                                .padding(horizontal = 9.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "${list.size}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = badgeFg
                            )
                        }
                    }

                    list.forEach { item ->
                        val exp = exports[item.id]
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = p.surface,
                            border = BorderStroke(1.dp, p.outline.copy(alpha = 0.40f))
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    FileTypeBadge(item.name, size = 40.dp)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = p.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (exp?.active == true) {
                                                exp.statusText ?: "Saving…"
                                            } else {
                                                "${FileExporter.formatBytes(item.totalBytes)} · Completed"
                                            },
                                            style = KiteFonts.MonoSm,
                                            color = if (exp?.active == true) p.success else p.textSecondary
                                        )
                                    }
                                    IconButton(onClick = { onRemove(item) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Remove", tint = p.textSecondary, modifier = Modifier.size(19.dp))
                                    }
                                }
                                if (exp?.active == true) {
                                    PillProgressBar(progress = exp.progress, color = p.success, height = 6.dp)
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    item.primaryFilePath?.let { path ->
                                        ActionChip(
                                            label = "Open",
                                            filled = true,
                                            leading = { OpenInNewGlyph(color = p.onPrimaryContainer, size = 15.dp) },
                                            onClick = { onOpen(path) }
                                        )
                                        ActionChip(
                                            label = "Share",
                                            filled = false,
                                            leading = { ShareGlyph(color = p.textPrimary, size = 15.dp) },
                                            onClick = { onShare(path) }
                                        )
                                        ActionChip(
                                            label = if (exp?.active == true) "Saving…" else "Save copy",
                                            filled = false,
                                            enabled = exp?.active != true,
                                            onClick = { onSave(item, path) }
                                        )
                                    }
                                    ActionChip(
                                        label = "Show in Downloads",
                                        filled = false,
                                        leading = { FolderIcon(color = p.textPrimary, size = 15.dp) },
                                        onClick = onShowInDownloads
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun ActionChip(
    label: String,
    filled: Boolean,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val p = KiteTheme.palette
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = when {
            !enabled -> p.surfaceSubtle.copy(alpha = 0.5f)
            filled -> p.primaryContainer
            else -> p.surfaceSubtle
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            leading?.invoke()
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (filled) p.onPrimaryContainer else p.textPrimary
            )
        }
    }
}

/** Right-hand Inspector panel on wide tablet screens. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InspectorPane(
    item: TorrentSnapshot?,
    exportState: ExportState?,
    speedHistory: List<ULong>,
    files: List<TorrentFile>,
    expanded: Boolean = false,
    onToggleExpand: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
    onExport: (String) -> Unit,
    onLoadFiles: () -> Unit,
    onRemove: () -> Unit,
    scrollable: Boolean = true,
    modifier: Modifier = Modifier
) {
    val p = KiteTheme.palette
    Surface(
        modifier = if (scrollable) modifier.fillMaxSize() else modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = p.surface,
        border = BorderStroke(1.dp, p.outline.copy(alpha = 0.40f))
    ) {
        if (item == null) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                KiteLogoMark(color = p.primary, size = 44.dp)
                Spacer(modifier = Modifier.height(12.dp))
                Text("Select a download", style = MaterialTheme.typography.titleMedium, color = p.textPrimary)
                Spacer(modifier = Modifier.height(4.dp))
                Text("Live speed, peers, DHT, and files appear here.", style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
            }
            return@Surface
        }

        val progress = if (item.totalBytes > 0uL) {
            (item.downloadedBytes.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f)
        } else 0f
        val isSeeding = item.state is TorrentState.Seeding
        val isDone = item.state is TorrentState.Completed || isSeeding
        val isPausedOrError = item.state is TorrentState.Paused || item.state is TorrentState.Error
        val remaining = if (item.totalBytes > item.downloadedBytes) item.totalBytes - item.downloadedBytes else 0uL

        Column(
            modifier = (if (scrollable) {
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            } else {
                Modifier.fillMaxWidth()
            }).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (onToggleExpand != null || onClose != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (expanded) "Live stats · Expanded" else "Live stats",
                        style = MaterialTheme.typography.labelMedium,
                        color = p.textSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (onToggleExpand != null) {
                            Surface(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onToggleExpand),
                                shape = CircleShape,
                                color = p.surfaceSubtle
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (expanded) {
                                        CollapseSplitGlyph(color = p.textPrimary, size = 16.dp)
                                    } else {
                                        ExpandGlyph(color = p.textPrimary, size = 16.dp)
                                    }
                                }
                            }
                        }
                        if (onClose != null) {
                            Surface(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onClose),
                                shape = CircleShape,
                                color = p.surfaceSubtle
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    CloseGlyph(color = p.textPrimary, size = 16.dp)
                                }
                            }
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileTypeBadge(item.name, size = 48.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = p.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${(progress * 100).toInt()}% · ${FileExporter.formatBytes(item.downloadedBytes)} / ${FileExporter.formatBytes(item.totalBytes)}",
                        style = KiteFonts.MonoSm,
                        color = p.textSecondary
                    )
                }
            }

            PillProgressBar(progress = progress, color = if (isDone) p.success else p.primary, height = 8.dp)

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isSeeding) {
                    Button(onClick = onPause) { Text("Stop seeding") }
                } else if (!isDone) {
                    if (isPausedOrError) {
                        Button(onClick = onResume) {
                            PlayIcon(color = p.onPrimary, size = 14.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Resume")
                        }
                    } else {
                        Button(onClick = onPause) {
                            PauseIcon(color = p.onPrimary, size = 14.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pause")
                        }
                    }
                }
                item.primaryFilePath?.let { path ->
                    if (isDone) {
                        Button(onClick = { onOpen(path) }) { Text("Open") }
                        FilledTonalButton(onClick = { onShare(path) }) { Text("Share") }
                        OutlinedButton(
                            onClick = { onExport(path) },
                            enabled = exportState?.active != true
                        ) {
                            Text(if (exportState?.active == true) "Saving ${(exportState.progress * 100).toInt()}%" else "Save")
                        }
                    }
                }
                IconButton(onClick = onRemove) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Remove", tint = p.error)
                }
            }

            exportState?.let { exp ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = p.successContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(exp.statusText ?: "Saving…", style = KiteFonts.MonoSm, color = p.onSuccessContainer)
                        if (exp.active) {
                            Spacer(modifier = Modifier.height(6.dp))
                            PillProgressBar(exp.progress, p.success, p.surface, 4.dp)
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricBox("Download", FileExporter.formatSpeed(item.downloadBps), p.primary, Modifier.weight(1f))
                MetricBox("Upload", FileExporter.formatSpeed(item.uploadBps), p.textPrimary, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricBox("Peers · DHT", "${item.connectedPeers} · ${item.dhtNodes}", p.textPrimary, Modifier.weight(1f))
                MetricBox(
                    if (isDone) "Total size" else "ETA",
                    if (isDone) FileExporter.formatBytes(item.totalBytes) else FileExporter.formatEta(remaining, item.downloadBps),
                    p.textPrimary,
                    Modifier.weight(1f)
                )
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = p.background,
                border = BorderStroke(1.dp, p.outline.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Throughput", style = MaterialTheme.typography.labelMedium, color = p.textSecondary)
                    Spacer(modifier = Modifier.height(8.dp))
                    ThroughputSparkline(
                        speedHistory,
                        modifier = Modifier.fillMaxWidth().height(if (expanded) 160.dp else 76.dp)
                    )
                }
            }

            item.diagnosticHint?.let { hint ->
                Surface(shape = RoundedCornerShape(12.dp), color = p.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = p.onPrimaryContainer, modifier = Modifier.padding(12.dp))
                }
            }

            HorizontalDivider(color = p.outline.copy(alpha = 0.25f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Files", style = MaterialTheme.typography.labelLarge, color = p.textPrimary)
                if (files.isEmpty()) TextButton(onClick = onLoadFiles) { Text("Load files") }
            }
            files.forEach { f ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(f.path, style = MaterialTheme.typography.bodySmall, color = p.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
                    Text(FileExporter.formatBytes(f.sizeBytes), style = KiteFonts.MonoSm, color = p.textSecondary)
                }
            }
            Spacer(modifier = Modifier.height(72.dp))
        }
    }
}

@Composable
private fun MetricBox(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    val p = KiteTheme.palette
    Surface(modifier = modifier, shape = RoundedCornerShape(12.dp), color = p.background, border = BorderStroke(1.dp, p.outline.copy(alpha = 0.35f))) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
            Spacer(modifier = Modifier.height(2.dp))
            Text(value, style = KiteFonts.MonoSm.copy(fontSize = 14.sp), color = valueColor)
        }
    }
}

/** Exact Stitch 5-card Settings screen + collapsible Advanced engine card. */
@Composable
fun SettingsScreen(
    settings: KiteSettings,
    batteryHealthy: Boolean,
    onOpenDownloadsFolder: () -> Unit,
    onUpdateLimits: (Float, Float) -> Unit,
    onUpdate: ((KiteSettings) -> KiteSettings) -> Unit
) {
    val p = KiteTheme.palette
    val context = LocalContext.current
    val dividerColor = p.outline.copy(alpha = 0.25f)
    var showBatteryDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var proxyDraft by remember(settings.proxyUrl) { mutableStateOf(settings.proxyUrl) }
    var proxyError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Appearance
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PaletteGlyph(color = p.primary, size = 20.dp)
                Text("Appearance", style = MaterialTheme.typography.titleMedium, color = p.textPrimary)
            }
            Spacer(modifier = Modifier.height(12.dp))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (p.isDark) p.surfaceSubtle else p.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        val active = settings.themeMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) p.primary else Color.Transparent)
                                .clickable { onUpdate { it.copy(themeMode = mode) } }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) p.onPrimary else p.textSecondary
                            )
                        }
                    }
                }
            }
        }

        // 2. Storage & Auto-save
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FolderIcon(color = p.primary, size = 20.dp)
                Text("Storage & Auto-save", style = MaterialTheme.typography.titleMedium, color = p.textPrimary)
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenDownloadsFolder).padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Download folder", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                    Text("Downloads/KiteTorrent", style = KiteFonts.MonoSm, color = p.textSecondary)
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = p.textSecondary)
            }
            HorizontalDivider(color = dividerColor)
            Spacer(modifier = Modifier.height(12.dp))
            PrefSwitchRow(
                title = "Auto-save completed files",
                subtitle = "Export finished downloads to public storage.",
                checked = settings.autoSaveOnComplete,
                onCheckedChange = { v -> onUpdate { it.copy(autoSaveOnComplete = v) } }
            )
            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
            PrefSwitchRow(
                title = "Stop seeding on complete",
                subtitle = "Shut down engine at 100% to save battery.",
                checked = settings.stopSeedingOnComplete,
                onCheckedChange = { v -> onUpdate { it.copy(stopSeedingOnComplete = v) } }
            )
        }

        // 3. Bandwidth & Wi-Fi only
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WifiGlyph(color = p.primary, size = 20.dp)
                Text("Bandwidth & Wi-Fi only", style = MaterialTheme.typography.titleMedium, color = p.textPrimary)
            }
            Spacer(modifier = Modifier.height(12.dp))
            PrefSwitchRow(
                title = "Wi-Fi only downloads",
                subtitle = "Pause active transfers automatically on cellular data.",
                checked = settings.wifiOnly,
                onCheckedChange = { v -> onUpdate { it.copy(wifiOnly = v) } }
            )
            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
            PrefSwitchRow(
                title = "Enable DHT",
                subtitle = "Discover peers without trackers (next engine start).",
                checked = settings.enableDht,
                onCheckedChange = { v -> onUpdate { it.copy(enableDht = v) } }
            )
            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showSpeedDialog = true },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Speed limits", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                    Text(
                        "Down: ${AppSettings.formatLimit(settings.downloadLimitMbps)} · Up: ${AppSettings.formatLimit(settings.uploadLimitMbps)}",
                        style = KiteFonts.MonoSm,
                        color = p.textSecondary
                    )
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = p.textSecondary)
            }
        }

        // 3b. Advanced engine tuning (max-throttle defaults, collapsible)
        SettingsCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAdvanced = !showAdvanced },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Advanced engine", style = MaterialTheme.typography.titleMedium, color = p.textPrimary)
                    Text(
                        "Peers: ${settings.peerLimit} · ${settings.transport.label} · Queue: ${if (settings.maxConcurrentDownloads == 0) "Max" else settings.maxConcurrentDownloads}",
                        style = KiteFonts.MonoSm,
                        color = p.textSecondary
                    )
                }
                Text(
                    text = if (showAdvanced) "Hide" else "Tune",
                    style = MaterialTheme.typography.labelMedium,
                    color = p.primary
                )
            }
            if (showAdvanced) {
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = dividerColor)
                Spacer(modifier = Modifier.height(12.dp))

                Text("Peer limit per torrent", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                Spacer(modifier = Modifier.height(6.dp))
                SegmentedChoices(
                    options = listOf(100 to "100", 200 to "200", 250 to "250", 350 to "350"),
                    selected = settings.peerLimit,
                    onSelect = { v -> onUpdate { it.copy(peerLimit = v) } }
                )

                Spacer(modifier = Modifier.height(12.dp))
                Text("Max concurrent downloads", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                Spacer(modifier = Modifier.height(6.dp))
                SegmentedChoices(
                    options = listOf(1 to "1", 2 to "2", 3 to "3", 0 to "Max"),
                    selected = settings.maxConcurrentDownloads,
                    onSelect = { v -> onUpdate { it.copy(maxConcurrentDownloads = v) } }
                )

                Spacer(modifier = Modifier.height(12.dp))
                Text("Transport protocol", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                Spacer(modifier = Modifier.height(6.dp))
                SegmentedChoices(
                    options = TransportPreference.entries.map { it to it.label },
                    selected = settings.transport,
                    onSelect = { v -> onUpdate { it.copy(transport = v) } }
                )

                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
                PrefSwitchRow(
                    title = "Local Service Discovery (LSD)",
                    subtitle = "Find peers on the same Wi-Fi LAN.",
                    checked = settings.enableLsd,
                    onCheckedChange = { v -> onUpdate { it.copy(enableLsd = v) } }
                )
                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
                PrefSwitchRow(
                    title = "UPnP port forwarding",
                    subtitle = "Open router port for incoming peers.",
                    checked = settings.enableUpnp,
                    onCheckedChange = { v -> onUpdate { it.copy(enableUpnp = v) } }
                )
                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
                PrefSwitchRow(
                    title = "Force IPv4 only",
                    subtitle = "Fix stalls on broken carrier IPv6 networks.",
                    checked = settings.ipv4Only,
                    onCheckedChange = { v -> onUpdate { it.copy(ipv4Only = v) } }
                )
                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
                Text("SOCKS5 proxy (optional)", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = proxyDraft,
                    onValueChange = {
                        proxyDraft = it
                        proxyError = null
                    },
                    placeholder = { Text("socks5://127.0.0.1:9050", style = KiteFonts.MonoSm) },
                    singleLine = true,
                    isError = proxyError != null,
                    supportingText = {
                        Text(
                            proxyError ?: "Applies on next engine start. Only socks5:// is allowed; disables DHT, LSD, UPnP & inbound ports to prevent IP leaks.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            proxyDraft = ""
                            proxyError = null
                            onUpdate { it.copy(proxyUrl = "") }
                        },
                        shape = RoundedCornerShape(999.dp)
                    ) { Text("Clear") }
                    Button(
                        onClick = {
                            val trimmed = proxyDraft.trim()
                            if (trimmed.isNotEmpty() && !trimmed.startsWith("socks5://", ignoreCase = true)) {
                                proxyError = "Must start with socks5://"
                            } else {
                                proxyError = null
                                onUpdate { it.copy(proxyUrl = trimmed) }
                            }
                        },
                        shape = RoundedCornerShape(999.dp)
                    ) { Text("Save proxy") }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Protocol & peer changes apply the next time the engine starts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.textSecondary
                )
            }
        }

        // 4. Battery & Background health
        SettingsCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showBatteryDialog = true },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BatteryGlyph(color = p.primary, size = 20.dp)
                    Text("Battery & Background health", style = MaterialTheme.typography.titleMedium, color = p.textPrimary)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (batteryHealthy) p.successContainer else p.warningContainer)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (batteryHealthy) "Healthy" else "Optimized",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (batteryHealthy) p.onSuccessContainer else p.warning
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showBatteryDialog = true },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Engine stops completely with zero background wake locks when no downloads are active.",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.textSecondary,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = p.textSecondary)
            }
            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
            PrefSwitchRow(
                title = "Pause on low battery (15%)",
                subtitle = null,
                checked = settings.pauseOnLowBattery,
                onCheckedChange = { v -> onUpdate { it.copy(pauseOnLowBattery = v) } }
            )
        }

        // 5. About & Open Source
        SettingsCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAboutDialog = true }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ShieldCheckIcon(color = p.primary, size = 20.dp)
                    Text("About & Open Source", style = MaterialTheme.typography.titleMedium, color = p.textPrimary)
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("KiteTorrent for Android", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                    Text("v0.1.0", style = KiteFonts.MonoSm, color = p.textSecondary)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Licensed under Apache-2.0. Zero ads, zero analytics, zero All Files Access permission.",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.textSecondary
                )
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }

    if (showSpeedDialog) {
        var dl by remember { mutableStateOf(settings.downloadLimitMbps) }
        var ul by remember { mutableStateOf(settings.uploadLimitMbps) }
        AlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = p.surface,
            title = { Text("Speed limits", style = MaterialTheme.typography.titleMedium, color = p.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        "Applies live to the Rust engine with no restart. Set to 0 for max throttle (Unlimited).",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.textSecondary
                    )
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Download", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                            Text(AppSettings.formatLimit(dl), style = KiteFonts.MonoSm, color = p.primary)
                        }
                        Slider(
                            value = dl,
                            onValueChange = { dl = (it * 2f).roundToInt() / 2f },
                            valueRange = 0f..50f
                        )
                    }
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Upload", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                            Text(AppSettings.formatLimit(ul), style = KiteFonts.MonoSm, color = p.primary)
                        }
                        Slider(
                            value = ul,
                            onValueChange = { ul = (it * 2f).roundToInt() / 2f },
                            valueRange = 0f..25f
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showSpeedDialog = false }) { Text("Cancel") }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateLimits(dl, ul)
                        showSpeedDialog = false
                    },
                    shape = RoundedCornerShape(999.dp)
                ) { Text("Apply") }
            }
        )
    }

    if (showBatteryDialog) {
        val batteryIntent = remember {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 100
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val networkLabel = remember {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            when {
                caps == null -> "Offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
                else -> "Other"
            }
        }
        AlertDialog(
            onDismissRequest = { showBatteryDialog = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = p.surface,
            title = { Text("Background health", style = MaterialTheme.typography.titleMedium, color = p.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DialogMetricRow("Battery level", "$percent%")
                    HorizontalDivider(color = dividerColor)
                    DialogMetricRow("Power source", if (charging) "Charging" else "On battery")
                    HorizontalDivider(color = dividerColor)
                    DialogMetricRow("Active network", networkLabel)
                    HorizontalDivider(color = dividerColor)
                    DialogMetricRow("Optimization", if (batteryHealthy) "Unrestricted" else "Battery optimized")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }.onFailure {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
                        }
                    }
                }) { Text("System settings") }
            },
            confirmButton = {
                TextButton(onClick = { showBatteryDialog = false }) { Text("Done") }
            }
        )
    }

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = p.surface,
            title = { Text("Open Source & Build", style = MaterialTheme.typography.titleMedium, color = p.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DialogMetricRow("KiteTorrent for Android", "v0.1.3")
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Apache License 2.0", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                    Text(
                        "No trackers, no telemetry, no ads, and zero All Files Access permission.",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.textSecondary
                    )
                    HorizontalDivider(color = dividerColor)
                    Text(
                        "Engine: Pure Rust (librqbit 9.1.0 + rustls + UniFFI)\nUI: Jetpack Compose, Material 3",
                        style = KiteFonts.MonoSm,
                        color = p.textSecondary
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) { Text("Done") }
            }
        )
    }
}

@Composable
private fun <T> SegmentedChoices(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    val p = KiteTheme.palette
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (p.isDark) p.surfaceSubtle else p.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { (value, label) ->
                val active = value == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (active) p.primary else Color.Transparent)
                        .clickable { onSelect(value) }
                        .padding(vertical = 8.dp, horizontal = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) p.onPrimary else p.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun DialogMetricRow(label: String, value: String) {
    val p = KiteTheme.palette
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = p.textSecondary)
        Text(value, style = KiteFonts.MonoSm, color = p.textPrimary)
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    val p = KiteTheme.palette
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = p.surface,
        border = BorderStroke(1.dp, p.outline.copy(alpha = 0.40f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun KiteSwitch(checked: Boolean, modifier: Modifier = Modifier) {
    val p = KiteTheme.palette
    val trackColor by animateColorAsState(
        targetValue = if (checked) p.primary else p.surfaceHighest,
        animationSpec = tween(durationMillis = 120),
        label = "switchTrack"
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) p.primary else p.outlineStrong,
        animationSpec = tween(durationMillis = 120),
        label = "switchBorder"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) p.onPrimary else p.outlineStrong,
        animationSpec = tween(durationMillis = 120),
        label = "switchThumbColor"
    )
    val thumbSize by animateDpAsState(
        targetValue = if (checked) 20.dp else 16.dp,
        animationSpec = spring(stiffness = 700f),
        label = "switchThumbSize"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 2.dp,
        animationSpec = spring(stiffness = 700f),
        label = "switchThumbOffset"
    )
    Box(
        modifier = modifier
            .size(width = 48.dp, height = 28.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(width = 2.dp, color = borderColor, shape = CircleShape)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(thumbSize)
                .clip(CircleShape)
                .background(thumbColor)
        )
    }
}

@Composable
private fun PrefSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val p = KiteTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .toggleable(
                value = checked,
                role = Role.Switch,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                onValueChange = onCheckedChange
            )
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
            }
        }
        KiteSwitch(checked = checked)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTorrentSheet(
    magnetInput: String,
    onMagnetChange: (String) -> Unit,
    onPasteClipboard: () -> Unit,
    onImportFile: () -> Unit,
    onStartMagnet: () -> Unit,
    onDismiss: () -> Unit
) {
    val p = KiteTheme.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = p.surface
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    KiteHeaderMark(color = p.onPrimaryContainer, size = 18.dp)
                }
                Text("Add torrent", style = MaterialTheme.typography.titleLarge, color = p.textPrimary)
            }

            OutlinedTextField(
                value = magnetInput,
                onValueChange = onMagnetChange,
                label = { Text("Magnet link") },
                placeholder = { Text("magnet:?xt=urn:btih:…") },
                maxLines = 4,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = p.primary,
                    unfocusedBorderColor = p.outline
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onPasteClipboard,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, p.outline),
                    modifier = Modifier.weight(1f)
                ) { Text("Paste link", color = p.textPrimary) }
                Button(
                    onClick = onStartMagnet,
                    enabled = magnetInput.trim().isNotEmpty(),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("Start download") }
            }

            HorizontalDivider(color = p.outline.copy(alpha = 0.25f))

            Surface(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onImportFile),
                shape = RoundedCornerShape(14.dp),
                color = p.surfaceLow,
                border = BorderStroke(1.dp, p.outline.copy(alpha = 0.35f))
            ) {
                Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(p.secondaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        UploadFileGlyph(color = p.onSecondaryContainer, size = 20.dp)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text("Import .torrent file", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                        Text("Works with zero storage permissions", style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
                    }
                }
            }
        }
    }
}
