package dev.thelinuxdev.kitetorrent.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import uniffi.kitetorrent_core.TorrentFile

data class ExportState(
    val active: Boolean = false,
    val progress: Float = 0f,
    val statusText: String? = null,
    val failed: Boolean = false
)

object FileExporter {

    private const val PREFS_AUTO_SAVE = "kitetorrent_exports"
    private const val KEY_EXPORTED_IDS = "exported_torrent_ids"
    private const val KEY_INTERNAL_ROOT = "use_internal_root"
    private const val MAX_NAME_BYTES = 200
    private const val FREE_SPACE_RESERVE = 50L * 1024 * 1024

    private val exportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val exportSlots = Semaphore(2)
    private val activeExports = ConcurrentHashMap.newKeySet<String>()
    private val cancelledExports = ConcurrentHashMap.newKeySet<String>()

    private val _exports = MutableStateFlow<Map<String, ExportState>>(emptyMap())
    val exports: StateFlow<Map<String, ExportState>> = _exports.asStateFlow()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_AUTO_SAVE, Context.MODE_PRIVATE)

    val hasActiveExports: Boolean get() = activeExports.isNotEmpty()

    fun isExporting(torrentId: String) = torrentId in activeExports

    fun hasAutoSaved(context: Context, torrentId: String): Boolean =
        prefs(context).getStringSet(KEY_EXPORTED_IDS, emptySet())?.contains(torrentId) == true

    @Synchronized
    fun markAutoSaved(context: Context, torrentId: String) {
        val next = (prefs(context).getStringSet(KEY_EXPORTED_IDS, emptySet()) ?: emptySet()).toMutableSet()
        if (next.add(torrentId)) {
            prefs(context).edit().putStringSet(KEY_EXPORTED_IDS, next).apply()
        }
    }

    /** Stops any running export for this torrent and forgets its saved mark. */
    @Synchronized
    fun forget(context: Context, torrentId: String) {
        if (torrentId in activeExports) cancelledExports.add(torrentId)
        _exports.update { it - torrentId }
        val current = prefs(context).getStringSet(KEY_EXPORTED_IDS, emptySet()) ?: return
        if (torrentId in current) {
            prefs(context).edit().putStringSet(KEY_EXPORTED_IDS, current - torrentId).apply()
        }
    }

    @Synchronized
    fun forgetSavedMark(context: Context, torrentId: String) {
        val current = prefs(context).getStringSet(KEY_EXPORTED_IDS, emptySet()) ?: return
        prefs(context).edit().putStringSet(KEY_EXPORTED_IDS, current - torrentId).apply()
        _exports.update { it - torrentId }
    }

    /**
     * Zero-permission app-specific storage path where Rust gets full POSIX random-access I/O.
     * The root is chosen once, so a temporarily missing volume is an error and never an empty library.
     */
    fun getDownloadDir(context: Context): File {
        val prefs = prefs(context)
        val external = context.getExternalFilesDir(null)
            ?.takeIf { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED }
        val internal = File(context.filesDir, "torrents")
        val useInternal = if (prefs.contains(KEY_INTERNAL_ROOT)) {
            prefs.getBoolean(KEY_INTERNAL_ROOT, false)
        } else {
            val hasSaved = File(getStateDir(context), "session.json").exists()
            if (external == null && hasSaved && internal.list().isNullOrEmpty()) {
                error("Storage is unavailable. Try again in a moment.")
            }
            val choice = external == null || (internal.list()?.isNotEmpty() == true &&
                File(external, "torrents").list().isNullOrEmpty())
            prefs.edit().putBoolean(KEY_INTERNAL_ROOT, choice).apply()
            choice
        }
        val dir = if (useInternal) internal
        else File(external ?: error("Storage is unavailable. Try again in a moment."), "torrents")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getStateDir(context: Context): File {
        val dir = File(context.filesDir, "engine_state")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun isInsideAllowedRoots(context: Context, file: File): Boolean {
        val canonicalTarget = runCatching { file.canonicalFile }.getOrNull() ?: return false
        val allowedRoots = buildList {
            context.getExternalFilesDir(null)?.let { add(File(it, "torrents")) }
            add(File(context.filesDir, "torrents"))
        }
        return allowedRoots.any { root ->
            val canonicalRoot = runCatching { root.canonicalFile }.getOrNull() ?: return@any false
            canonicalTarget.path.startsWith("${canonicalRoot.path}${File.separator}")
        }
    }

    fun sanitizeFileName(raw: String): String {
        val stripped = buildString {
            for (c in raw) {
                when {
                    c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt() &&
                        c != '\u200C' && c != '\u200D' -> Unit
                    c in "\"*/:<>?\\|" -> append('_')
                    else -> append(c)
                }
            }
        }.trim().trimStart('.').trim()
        if (stripped.isEmpty()) return "download.bin"
        if (stripped.toByteArray().size <= MAX_NAME_BYTES) return stripped

        val dot = stripped.lastIndexOf('.')
        val ext = if (dot > 0 && stripped.length - dot <= 12) stripped.substring(dot) else ""
        var budget = MAX_NAME_BYTES - ext.toByteArray().size
        val stem = StringBuilder()
        var i = 0
        val end = stripped.length - ext.length
        while (i < end) {
            val cp = stripped.codePointAt(i)
            val chars = String(Character.toChars(cp))
            budget -= chars.toByteArray().size
            if (budget < 0) break
            stem.append(chars)
            i += chars.length
        }
        return stem.toString().trimEnd() + ext
    }

    /** Folder under Downloads/KiteTorrent for one file; multi-file torrents keep their structure. */
    fun exportSubfolder(torrentName: String, relativePath: String, multiFile: Boolean): String {
        if (!multiFile) return ""
        val parents = relativePath.split('/').dropLast(1).filter { it.isNotEmpty() }
        return (listOf(torrentName) + parents).joinToString("/") { sanitizeFileName(it) }
    }

    /**
     * Copies every selected file of a torrent to Downloads/KiteTorrent. Files already there are
     * skipped, so retries and repeated taps never create duplicates.
     */
    fun startExport(
        context: Context,
        torrentId: String,
        torrentName: String,
        files: List<TorrentFile>,
        onDone: (Result<Unit>) -> Unit = {}
    ): Boolean {
        if (!activeExports.add(torrentId)) return false
        cancelledExports.remove(torrentId)
        val appContext = context.applicationContext
        updateExport(torrentId, ExportState(active = true, progress = 0f, statusText = "Saving 0%…"))

        exportScope.launch {
            val result = exportSlots.withPermit {
                runCatching { exportAll(appContext, torrentId, torrentName, files) }
            }
            synchronized(this@FileExporter) {
                activeExports.remove(torrentId)
                if (cancelledExports.remove(torrentId)) {
                    _exports.update { it - torrentId }
                    return@launch
                }
                if (result.isSuccess) {
                    markAutoSaved(appContext, torrentId)
                    updateExport(
                        torrentId,
                        ExportState(progress = 1f, statusText = "Saved to Downloads/KiteTorrent")
                    )
                } else {
                    updateExport(
                        torrentId,
                        ExportState(statusText = "Save failed: ${result.exceptionOrNull()?.message}", failed = true)
                    )
                }
            }
            onDone(result)
        }
        return true
    }

    private fun updateExport(id: String, state: ExportState) {
        _exports.update { it + (id to state) }
    }

    private fun exportAll(context: Context, id: String, name: String, files: List<TorrentFile>) {
        val selected = files.filter { it.selected }
        require(selected.isNotEmpty()) { "No files to save" }
        val multiFile = files.size > 1
        val base = "${Environment.DIRECTORY_DOWNLOADS}/KiteTorrent"

        val todo = selected.mapNotNull { f ->
            val source = resolveFile(context, File(f.absolutePath)) ?: error("${f.path} is missing")
            val sub = exportSubfolder(name, f.path, multiFile)
            val folder = if (sub.isEmpty()) "$base/" else "$base/$sub/"
            val safeName = sanitizeFileName(source.name)
            if (alreadyExported(context, folder, safeName, source.length())) null
            else Triple(source, folder, safeName)
        }
        val total = todo.sumOf { it.first.length() }
        if (todo.isNotEmpty()) {
            val free = availableBytes(context, todo.first().first)
            if (total + FREE_SPACE_RESERVE > free) {
                error("Not enough storage (${formatBytes(total.toULong())} needed)")
            }
        }

        val buffer = ByteArray(1024 * 1024)
        var copied = 0L
        var lastPct = 0
        for ((source, folder, safeName) in todo) {
            checkCancelled(id)
            copyToDownloads(context, source, folder, safeName, buffer) { read ->
                checkCancelled(id)
                copied += read
                val pct = ((copied * 100L) / total.coerceAtLeast(1L)).toInt().coerceIn(0, 100)
                if (pct != lastPct) {
                    lastPct = pct
                    updateExport(id, ExportState(active = true, progress = pct / 100f, statusText = "Saving $pct%…"))
                }
            }
        }
        checkCancelled(id)
    }

    private fun checkCancelled(id: String) {
        if (id in cancelledExports) throw CancellationException("Export cancelled")
    }

    private fun availableBytes(context: Context, file: File): Long = runCatching {
        val sm = context.getSystemService(StorageManager::class.java)
        sm.getAllocatableBytes(sm.getUuidForPath(file))
    }.getOrElse { file.usableSpace }

    private fun alreadyExported(context: Context, folder: String, name: String, size: Long): Boolean {
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        return context.contentResolver.query(
            collection,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.RELATIVE_PATH} = ? AND ${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.SIZE} = ?",
            arrayOf(folder, name, size.toString()),
            null
        )?.use { c ->
            c.moveToFirst() && runCatching {
                context.contentResolver.openFileDescriptor(ContentUris.withAppendedId(collection, c.getLong(0)), "r")
                    ?.use { true } ?: false
            }.getOrDefault(false)
        } ?: false
    }

    /** Fast buffered copy via MediaStore; deletes the pending row on failure. */
    private fun copyToDownloads(
        context: Context,
        source: File,
        folder: String,
        safeName: String,
        buffer: ByteArray,
        onBytes: (Int) -> Unit
    ) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, guessMimeType(safeName))
            put(MediaStore.Downloads.RELATIVE_PATH, folder)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Downloads folder is unavailable")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        onBytes(read)
                    }
                }
                out.flush()
            } ?: error("Cannot write to Downloads")

            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            if (resolver.update(uri, values, null, null) <= 0) {
                error("MediaStore failed to finalize file")
            }
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    fun fileExists(context: Context, path: File): Boolean = resolveFile(context, path) != null

    private fun contentUri(context: Context, path: File): Pair<File, Uri>? {
        val file = resolveFile(context, path) ?: return null
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull() ?: return null
        return file to uri
    }

    /** Opens a downloaded file in the user's preferred app using FileProvider. */
    fun openWithExternalApp(context: Context, sourcePath: File): Boolean {
        val (file, uri) = contentUri(context, sourcePath) ?: return false
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, guessMimeType(file.name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(Intent.createChooser(intent, "Open with"))
            true
        }.getOrDefault(false)
    }

    fun shareFiles(context: Context, paths: List<File>): Boolean {
        val items = paths.take(100).mapNotNull { contentUri(context, it) }
        if (items.isEmpty()) return false
        val intent = if (items.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = guessMimeType(items[0].first.name)
                putExtra(Intent.EXTRA_STREAM, items[0].second)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = items.map { guessMimeType(it.first.name) }.distinct().singleOrNull() ?: "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(items.map { it.second }))
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(Intent.createChooser(intent, "Share"))
            true
        }.getOrDefault(false)
    }

    fun openDownloadsFolder(context: Context): Boolean {
        val intent = Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun formatSpeed(bps: ULong): String = when {
        bps >= 1_000_000uL -> "%.1f MB/s".format(bps.toDouble() / 1_000_000.0)
        bps >= 1_000uL -> "%.0f KB/s".format(bps.toDouble() / 1_000.0)
        else -> "$bps B/s"
    }

    fun formatBytes(bytes: ULong): String = when {
        bytes >= 1_000_000_000uL -> "%.2f GB".format(bytes.toDouble() / 1_000_000_000.0)
        bytes >= 1_000_000uL -> "%.1f MB".format(bytes.toDouble() / 1_000_000.0)
        bytes >= 1_000uL -> "%.0f KB".format(bytes.toDouble() / 1_000.0)
        else -> "$bytes B"
    }

    fun formatEta(remainingBytes: ULong, bps: ULong): String {
        if (bps == 0uL || remainingBytes == 0uL) return "∞"
        val secs = remainingBytes / bps
        val h = secs / 3600uL
        val m = (secs % 3600uL) / 60uL
        val s = secs % 60uL
        return when {
            h > 0uL -> "${h}h ${m}m"
            m > 0uL -> "${m}m ${s}s"
            else -> "${s}s"
        }
    }

    private fun resolveFile(context: Context, path: File): File? =
        path.takeIf { it.isFile && isInsideAllowedRoots(context, it) }

    private fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
    }
}
