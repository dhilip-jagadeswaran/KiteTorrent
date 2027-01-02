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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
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
import dev.thelinuxdev.kitetorrent.BuildConfig
import dev.thelinuxdev.kitetorrent.R
import dev.thelinuxdev.kitetorrent.data.AppSettings
import dev.thelinuxdev.kitetorrent.data.ExportState
import dev.thelinuxdev.kitetorrent.data.FileExporter
import dev.thelinuxdev.kitetorrent.data.KiteSettings
import dev.thelinuxdev.kitetorrent.data.ThemeMode
import dev.thelinuxdev.kitetorrent.data.EncryptionPreference
import dev.thelinuxdev.kitetorrent.data.TransportPreference
import dev.thelinuxdev.kitetorrent.service.isFinished
import dev.thelinuxdev.kitetorrent.service.userMessage
import kotlin.math.roundToInt
import uniffi.kitetorrent_core.TorrentFile
import uniffi.kitetorrent_core.TorrentSnapshot
import uniffi.kitetorrent_core.TorrentState
import uniffi.kitetorrent_core.validateProxyUrl

/** Screen-reader label for controls drawn without text. */
fun Modifier.a11y(label: String): Modifier = semantics { contentDescription = label }

/** The real file name, so a torrent called "movie.mkv" can't disguise what it contains. */
private val TorrentSnapshot.typeName: String
    get() = primaryFilePath?.substringAfterLast('/') ?: ""

private fun statusText(item: TorrentSnapshot, label: String?, pct: Int): String {
    val remaining = if (item.totalBytes > item.downloadedBytes) item.totalBytes - item.downloadedBytes else 0uL
    return when {
        label != null -> label
        item.state is TorrentState.Error -> "Error · Tap for details"
        item.checking && !item.state.isFinished -> "Checking files…"
        item.state is TorrentState.Completed -> "Completed · Ready in Library"
        item.state is TorrentState.Paused -> if (item.pendingMagnet != null) "Paused" else "Paused · $pct% complete"
        item.state is TorrentState.Seeding -> "Seeding · ↑ ${FileExporter.formatSpeed(item.uploadBps)} · ${item.connectedPeers}p"
        item.state is TorrentState.Downloading -> if (item.downloadBps == 0uL && item.connectedPeers == 0u) {
            "Stalled · 0 peers · ${item.dhtNodes} DHT"
        } else {
            "${FileExporter.formatSpeed(item.downloadBps)} · ${FileExporter.formatEta(remaining, item.downloadBps)} · ${item.connectedPeers}p"
        }
        item.state is TorrentState.FetchingMetadata -> "Fetching details from peers…"
        else -> "Connecting · ${item.dhtNodes} DHT nodes"
    }
}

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
        ext.isEmpty() || ext.length > 4 || !ext.all { it.isLetterOrDigit() } -> "FILE"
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
            val fillW = size.width * animated
            val isDark = trackColor.red < 0.25f && trackColor.green < 0.25f
            val fillBrush = Brush.horizontalGradient(
                colors = if (isDark) {
                    listOf(color.copy(alpha = 0.78f), color)
                } else {
                    listOf(color, color.copy(alpha = 0.88f))
                },
                startX = 0f,
                endX = fillW.coerceAtLeast(1f)
            )
            drawRoundRect(
                brush = fillBrush,
                size = Size(fillW, size.height),
                cornerRadius = r
            )
            // Subtle glossy top specular streak (pure Canvas, zero blur cost)
            if (fillW > size.height) {
                drawRoundRect(
                    color = Color.White.copy(alpha = if (isDark) 0.22f else 0.30f),
                    topLeft = Offset(size.height * 0.25f, size.height * 0.16f),
                    size = Size(fillW - size.height * 0.5f, size.height * 0.24f),
                    cornerRadius = CornerRadius(size.height * 0.12f, size.height * 0.12f)
                )
            }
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

/** Battery-friendly obsidian frosted-glass surface styling matching the app icon. */
@Composable
internal fun glassFill(palette: KitePalette = KiteTheme.palette): Color =
    palette.surface.copy(alpha = if (palette.isDark) 0.68f else 0.82f)

@Composable
internal fun glassBorder(
    selected: Boolean = false,
    palette: KitePalette = KiteTheme.palette
): BorderStroke = if (selected) {
    BorderStroke(
        1.5.dp,
        Brush.linearGradient(
            colors = if (palette.isDark) {
                listOf(palette.primary, Color(0xFFA78BFA).copy(alpha = 0.72f))
            } else {
                listOf(palette.primary, palette.primary.copy(alpha = 0.75f))
            }
        )
    )
} else {
    BorderStroke(
        width = 1.dp,
        brush = Brush.linearGradient(
            colors = if (palette.isDark) {
                listOf(
                    Color.White.copy(alpha = 0.22f),
                    palette.primary.copy(alpha = 0.18f),
                    palette.outline.copy(alpha = 0.22f)
                )
            } else {
                listOf(
                    Color.White.copy(alpha = 0.92f),
                    palette.outline.copy(alpha = 0.34f)
                )
            }
        )
    )
}

@Composable
internal fun Modifier.glassSheen(palette: KitePalette = KiteTheme.palette): Modifier =
    background(
        Brush.verticalGradient(
            colors = if (palette.isDark) {
                listOf(
                    Color.White.copy(alpha = 0.085f),
                    palette.primary.copy(alpha = 0.025f),
                    Color.Transparent
                )
            } else {
                listOf(
                    Color.White.copy(alpha = 0.42f),
                    Color.Transparent
                )
            }
        )
    )

@Composable
fun DownloadCard(
    item: TorrentSnapshot,
    selected: Boolean,
    exportState: ExportState?,
    wanted: Boolean,
    statusLabel: String?,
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
    val isError = item.state is TorrentState.Error
    val isPausedOrError = !wanted

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = glassFill(p),
        border = glassBorder(selected = selected, palette = p)
    ) {
        Column(modifier = Modifier.glassSheen(p).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FileTypeBadge(item.typeName, size = 44.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = p.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val exportFailed = exportState?.failed == true
                    val sub = if (exportState?.active == true || exportFailed) {
                        exportState?.statusText ?: "Saving…"
                    } else {
                        statusText(item, statusLabel, pct)
                    }
                    Text(
                        text = sub,
                        style = KiteFonts.MonoSm,
                        color = when {
                            exportFailed || (isError && statusLabel == null) -> p.error
                            exportState?.active == true -> p.success
                            else -> p.textSecondary
                        },
                        maxLines = if (exportFailed) 2 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(0.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!isDone || wanted) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClick = onTogglePauseResume)
                                .a11y(if (isPausedOrError) "Resume" else "Pause"),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                modifier = Modifier.size(38.dp),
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
                    }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onRemove)
                            .a11y("Remove"),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            modifier = Modifier.size(38.dp),
                            shape = CircleShape,
                            color = p.surfaceSubtle
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.Delete,
                                    contentDescription = null,
                                    tint = p.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PillProgressBar(
                    progress = if (exportState?.active == true) exportState.progress else progress,
                    color = when {
                        isDone || exportState?.active == true -> p.success
                        isError -> p.error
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
                        text = if (item.pendingMagnet != null) "Size unknown" else "${FileExporter.formatBytes(item.downloadedBytes)} of ${FileExporter.formatBytes(item.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = p.textSecondary
                    )
                    Text(
                        text = when {
                            exportState?.active == true -> "${(exportState.progress * 100).toInt()}% saved"
                            isDone -> "100% · Done"
                            isError -> "Failed"
                            isPausedOrError -> "Paused"
                            item.pendingMagnet != null -> ""
                            item.state is TorrentState.Paused -> "$pct%"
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
    onOpen: (TorrentSnapshot) -> Unit,
    onShare: (TorrentSnapshot) -> Unit,
    onShowInDownloads: () -> Unit,
    onSave: (TorrentSnapshot) -> Unit,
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

    val grouped = items.groupBy { categorizeFile(it.typeName) }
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
                            shape = RoundedCornerShape(20.dp),
                            color = glassFill(p),
                            border = glassBorder(palette = p)
                        ) {
                            Column(modifier = Modifier.glassSheen(p).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    FileTypeBadge(item.typeName, size = 40.dp)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = p.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = exp?.statusText ?: buildString {
                                                append(FileExporter.formatBytes(item.totalBytes))
                                                if (item.fileCount > 1u) append(" · ${item.fileCount} files")
                                                append(" · Completed")
                                            },
                                            style = KiteFonts.MonoSm,
                                            color = when {
                                                exp == null -> p.textSecondary
                                                exp.failed -> p.error
                                                else -> p.success
                                            }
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
                                    if (item.primaryFilePath != null) {
                                        ActionChip(
                                            label = if (item.fileCount > 1u) "Files" else "Open",
                                            filled = true,
                                            leading = { OpenInNewGlyph(color = p.onPrimaryContainer, size = 15.dp) },
                                            onClick = { onOpen(item) }
                                        )
                                        ActionChip(
                                            label = "Share",
                                            filled = false,
                                            leading = { ShareGlyph(color = p.textPrimary, size = 15.dp) },
                                            onClick = { onShare(item) }
                                        )
                                        ActionChip(
                                            label = if (exp?.active == true) "Saving…" else "Save to Downloads",
                                            filled = false,
                                            enabled = exp?.active != true,
                                            onClick = { onSave(item) }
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
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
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
    wanted: Boolean,
    statusLabel: String?,
    expanded: Boolean = false,
    onToggleExpand: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onOpen: (String) -> Unit,
    onShare: () -> Unit,
    onExport: () -> Unit,
    onLoadFiles: () -> Unit,
    onSelectFiles: (List<UInt>) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val p = KiteTheme.palette
    Surface(
        modifier = modifier.fillMaxSize(),
        shape = RoundedCornerShape(20.dp),
        color = glassFill(p),
        border = glassBorder(palette = p)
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
        val isDone = item.state.isFinished
        val isError = item.state is TorrentState.Error
        val remaining = if (item.totalBytes > item.downloadedBytes) item.totalBytes - item.downloadedBytes else 0uL

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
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
                    Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                        if (onToggleExpand != null) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button, onClick = onToggleExpand)
                                    .a11y(if (expanded) "Collapse" else "Expand"),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    modifier = Modifier.size(34.dp),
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
                        }
                        if (onClose != null) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button, onClick = onClose)
                                    .a11y("Close details"),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    modifier = Modifier.size(34.dp),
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
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileTypeBadge(item.typeName, size = 48.dp)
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
                        text = if (item.pendingMagnet != null) "Size unknown" else "${(progress * 100).toInt()}% · ${FileExporter.formatBytes(item.downloadedBytes)} / ${FileExporter.formatBytes(item.totalBytes)}",
                        style = KiteFonts.MonoSm,
                        color = p.textSecondary
                    )
                    Text(
                        text = statusText(item, statusLabel, (progress * 100).toInt()),
                        style = KiteFonts.MonoSm,
                        color = if (isError) p.error else p.textSecondary
                    )
                }
            }

            PillProgressBar(progress = progress, color = if (isDone) p.success else p.primary, height = 8.dp)

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isDone && wanted) {
                    Button(onClick = onPause) { Text("Stop seeding") }
                } else if (!isDone) {
                    if (!wanted) {
                        Button(onClick = onResume) {
                            PlayIcon(color = p.onPrimary, size = 14.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isError) "Retry" else "Resume")
                        }
                    } else {
                        Button(onClick = onPause) {
                            PauseIcon(color = p.onPrimary, size = 14.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pause")
                        }
                    }
                }
                if (isDone) {
                    if (item.fileCount <= 1u) {
                        item.primaryFilePath?.let { path -> Button(onClick = { onOpen(path) }) { Text("Open") } }
                    }
                    FilledTonalButton(onClick = onShare) { Text("Share") }
                    OutlinedButton(onClick = onExport, enabled = exportState?.active != true) {
                        Text(if (exportState?.active == true) "Saving ${(exportState.progress * 100).toInt()}%" else "Save")
                    }
                    if (!wanted) OutlinedButton(onClick = onResume) { Text("Start seeding") }
                }
                IconButton(onClick = onRemove) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Remove", tint = p.error)
                }
            }

            exportState?.let { exp ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (exp.failed) p.errorContainer else p.successContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(exp.statusText ?: "Saving…", style = KiteFonts.MonoSm, color = if (exp.failed) p.error else p.onSuccessContainer)
                        if (exp.active) {
                            Spacer(modifier = Modifier.height(6.dp))
                            PillProgressBar(exp.progress, p.success, p.surface, 4.dp)
                        }
                    }
                }
            }

            val fileList: @Composable () -> Unit = {
                HorizontalDivider(color = p.outline.copy(alpha = 0.25f))
                FileList(
                    id = item.id,
                    files = files,
                    pending = item.pendingMagnet != null,
                    canEdit = !isError && !item.checking && exportState?.active != true,
                    onLoadFiles = onLoadFiles,
                    onOpen = onOpen,
                    onSelectFiles = onSelectFiles
                )
            }
            if (isDone) fileList()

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
                Surface(shape = RoundedCornerShape(12.dp), color = if (isError) p.errorContainer else p.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = if (isError) p.error else p.onPrimaryContainer, modifier = Modifier.padding(12.dp))
                }
            }

            if (!isDone) fileList()
            Spacer(modifier = Modifier.height(72.dp))
        }
    }
}

@Composable
private fun FileList(
    id: String,
    files: List<TorrentFile>,
    pending: Boolean,
    canEdit: Boolean,
    onLoadFiles: () -> Unit,
    onOpen: (String) -> Unit,
    onSelectFiles: (List<UInt>) -> Unit
) {
    val p = KiteTheme.palette
    var draft by remember(id) { mutableStateOf<Set<UInt>?>(null) }
    val picked = draft
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (files.size > 1) "Files (${files.count { it.selected }} of ${files.size})" else "Files",
            style = MaterialTheme.typography.labelLarge,
            color = p.textPrimary,
            modifier = Modifier.weight(1f)
        )
        when {
            pending -> Unit
            files.isEmpty() -> TextButton(onClick = onLoadFiles) { Text("Load files") }
            picked != null -> {
                TextButton(onClick = { draft = null }) { Text("Cancel") }
                TextButton(
                    enabled = picked.isNotEmpty(),
                    onClick = {
                        onSelectFiles(picked.toList())
                        draft = null
                    }
                ) { Text("Apply") }
            }
            files.size > 1 && canEdit -> TextButton(
                onClick = { draft = files.filter { it.selected }.map { it.index }.toSet() }
            ) { Text("Choose") }
        }
    }
    if (pending) {
        Text("The file list appears once peers send it.", style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
        return
    }
    if (picked != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChip("All", filled = false) { draft = files.map { it.index }.toSet() }
            ActionChip("None", filled = false) { draft = emptySet() }
        }
    }
    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
        items(files, key = { it.index.toInt() }) { f ->
            val openable = picked == null && f.selected && f.complete
            val action = when {
                picked != null -> Modifier.toggleable(value = f.index in picked, role = Role.Checkbox) { on ->
                    draft = if (on) picked + f.index else picked - f.index
                }
                openable -> Modifier.clickable(onClickLabel = "Open", role = Role.Button) { onOpen(f.absolutePath) }
                else -> Modifier
            }
            Row(
                Modifier.fillMaxWidth().then(action).heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (picked != null) Checkbox(checked = f.index in picked, onCheckedChange = null)
                Text(
                    f.path,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (f.selected || picked != null) p.textPrimary else p.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (!f.selected && picked == null) "Skipped" else FileExporter.formatBytes(f.sizeBytes),
                    style = KiteFonts.MonoSm,
                    color = p.textSecondary
                )
                if (openable) OpenInNewGlyph(color = p.primary, size = 15.dp)
            }
        }
    }
}

/** Hides the password in scheme://user:password@host. */
private val MaskProxyPassword = VisualTransformation { text ->
    val s = text.text
    val start = s.indexOf("://") + 3
    val at = s.lastIndexOf('@')
    val colon = s.indexOf(':', start)
    val masked = if (start < 3 || at < 0 || colon < 0 || colon > at) s
    else s.substring(0, colon + 1) + "•".repeat(at - colon - 1) + s.substring(at)
    TransformedText(AnnotatedString(masked), OffsetMapping.Identity)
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
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    var proxyDraft by rememberSaveable(settings.proxyUrl) { mutableStateOf(settings.proxyUrl) }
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
            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
            PrefSwitchRow(
                title = "Use device font",
                subtitle = "Follow the font chosen in your device settings.",
                checked = settings.useDeviceFont,
                onCheckedChange = { v -> onUpdate { it.copy(useDeviceFont = v) } }
            )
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
                subtitle = "Copy finished downloads to Downloads/KiteTorrent. The copy uses extra storage.",
                checked = settings.autoSaveOnComplete,
                onCheckedChange = { v -> onUpdate { it.copy(autoSaveOnComplete = v) } }
            )
            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
            PrefSwitchRow(
                title = "Stop seeding on complete",
                subtitle = "Stop at 100% to save battery. When off, seeding ends after 2 hours or a ratio of 2.",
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
                subtitle = "Wait for an unmetered connection before transferring.",
                checked = settings.wifiOnly,
                onCheckedChange = { v -> onUpdate { it.copy(wifiOnly = v) } }
            )
            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
            PrefSwitchRow(
                title = "Enable DHT",
                subtitle = "Discover peers without trackers.",
                checked = settings.enableDht,
                onCheckedChange = { v -> onUpdate { it.copy(enableDht = v) } }
            )
            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
            PrefSwitchRow(
                title = "Extra public trackers",
                subtitle = "Ask seven well-known trackers for more peers. Never used for private torrents.",
                checked = settings.extraTrackers,
                onCheckedChange = { v -> onUpdate { it.copy(extraTrackers = v) } }
            )
            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
            PrefSwitchRow(
                title = "Require VPN",
                subtitle = "Transfer only through a VPN and stop if it disconnects.",
                checked = settings.requireVpn,
                onCheckedChange = { v -> onUpdate { it.copy(requireVpn = v) } }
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
                    options = listOf(50 to "50", 100 to "100", 200 to "200", 250 to "250", 350 to "350"),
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

                Spacer(modifier = Modifier.height(12.dp))
                Text("Peer encryption", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                Spacer(modifier = Modifier.height(6.dp))
                SegmentedChoices(
                    options = EncryptionPreference.entries.map { it to it.label },
                    selected = settings.encryption,
                    onSelect = { v -> onUpdate { it.copy(encryption = v) } }
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(settings.encryption.summary, style = MaterialTheme.typography.bodySmall, color = p.textSecondary)

                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 12.dp))
                PrefSwitchRow(
                    title = "Local Service Discovery (LSD)",
                    subtitle = "Find peers on the same network. Others on it can see what you download.",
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
                    visualTransformation = MaskProxyPassword,
                    isError = proxyError != null,
                    supportingText = {
                        Text(
                            proxyError ?: "socks5:// or socks5h://. Applies immediately. UDP trackers, DHT, LSD, UPnP and inbound ports are off while set, to prevent IP leaks.",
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
                            runCatching { validateProxyUrl(proxyDraft.trim()) }
                                .onSuccess { url ->
                                    proxyError = null
                                    proxyDraft = url
                                    onUpdate { it.copy(proxyUrl = url) }
                                }
                                .onFailure { proxyError = it.userMessage("Invalid proxy address") }
                        },
                        shape = RoundedCornerShape(999.dp)
                    ) { Text("Save proxy") }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Changes apply immediately and briefly restart active transfers.",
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
                    Text("v${BuildConfig.VERSION_NAME}", style = KiteFonts.MonoSm, color = p.textSecondary)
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
                        "Applies immediately. Slide fully right for unlimited. BitTorrent always uploads some data while downloading.",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.textSecondary
                    )
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Download", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                            Text(AppSettings.formatLimit(dl), style = KiteFonts.MonoSm, color = p.primary)
                        }
                        Slider(
                            value = AppSettings.limitStepIndex(dl).toFloat(),
                            onValueChange = { dl = AppSettings.LIMIT_STEPS[it.roundToInt()] },
                            valueRange = 0f..AppSettings.LIMIT_STEPS.lastIndex.toFloat(),
                            steps = AppSettings.LIMIT_STEPS.size - 2
                        )
                    }
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Upload", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                            Text(AppSettings.formatLimit(ul), style = KiteFonts.MonoSm, color = p.primary)
                        }
                        Slider(
                            value = AppSettings.limitStepIndex(ul).toFloat(),
                            onValueChange = { ul = AppSettings.LIMIT_STEPS[it.roundToInt()] },
                            valueRange = 0f..AppSettings.LIMIT_STEPS.lastIndex.toFloat(),
                            steps = AppSettings.LIMIT_STEPS.size - 2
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
                    DialogMetricRow("KiteTorrent for Android", "v${BuildConfig.VERSION_NAME}")
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Apache License 2.0", style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                    Text(
                        "No analytics, no telemetry, no ads, and zero All Files Access permission. Like any BitTorrent client, KiteTorrent shares your IP address with peers and trackers. Peer encryption only obscures traffic. Use a VPN or SOCKS5 proxy to hide your address.",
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
        shape = RoundedCornerShape(20.dp),
        color = glassFill(p),
        border = glassBorder(palette = p)
    ) {
        Column(modifier = Modifier.glassSheen(p).padding(16.dp)) { content() }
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
    error: String?,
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
                label = { Text("Magnet link or info hash") },
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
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
