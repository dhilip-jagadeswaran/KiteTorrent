package dev.thelinuxdev.kitetorrent.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ExportState(
    val active: Boolean = false,
    val progress: Float = 0f,
    val statusText: String? = null
)

object FileExporter {

    private const val PREFS_AUTO_SAVE = "kitetorrent_exports"
    private const val KEY_EXPORTED_IDS = "exported_torrent_ids"

    private val exportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeExports = ConcurrentHashMap.newKeySet<String>()

    private val _exports = MutableStateFlow<Map<String, ExportState>>(emptyMap())
    val exports: StateFlow<Map<String, ExportState>> = _exports.asStateFlow()

    fun hasAutoSaved(context: Context, torrentId: String): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_AUTO_SAVE, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_EXPORTED_IDS, emptySet())?.contains(torrentId) == true
    }

    fun markAutoSaved(context: Context, torrentId: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_AUTO_SAVE, Context.MODE_PRIVATE)
        val next = (prefs.getStringSet(KEY_EXPORTED_IDS, emptySet()) ?: emptySet()).toMutableSet()
        if (next.add(torrentId)) {
            prefs.edit().putStringSet(KEY_EXPORTED_IDS, next).apply()
        }
    }

    fun forgetAutoSaved(context: Context, torrentId: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_AUTO_SAVE, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(KEY_EXPORTED_IDS, emptySet()) ?: return
        if (torrentId in current) {
            val next = current.toMutableSet().apply { remove(torrentId) }
            prefs.edit().putStringSet(KEY_EXPORTED_IDS, next).apply()
        }
    }

    /**
     * Zero-permission app-specific storage path where Rust gets full POSIX random-access I/O.
     * Falls back to internal filesDir if external storage is temporarily unmounted.
     */
    fun getDownloadDir(context: Context): File {
        val root = context.getExternalFilesDir(null) ?: context.filesDir
        val dir = File(root, "torrents")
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
            val rootPath = canonicalRoot.path
            val targetPath = canonicalTarget.path
            targetPath == rootPath || targetPath.startsWith("$rootPath${File.separator}")
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val stripped = raw
            .replace('/', '_')
            .replace('\\', '_')
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
            .trim()
            .trimStart('.')
        return stripped.take(180).ifEmpty { "download.bin" }
    }

    /**
     * Starts a single guarded export per torrent ID so rapid taps can never spawn duplicate
     * multi-GB MediaStore copies, and runs off Activity lifecycle so switching apps won't abort it.
     */
    fun startExport(
        context: Context,
        torrentId: String,
        sourcePath: String,
        onDone: (Result<Uri>) -> Unit
    ): Boolean {
        if (!activeExports.add(torrentId)) return false
        val appContext = context.applicationContext
        updateExport(torrentId, ExportState(active = true, progress = 0f, statusText = "Saving 0%…"))

        exportScope.launch {
            val result = exportToDownloads(appContext, File(sourcePath)) { pct ->
                updateExport(
                    torrentId,
                    ExportState(
                        active = true,
                        progress = pct,
                        statusText = "Saving ${(pct * 100).toInt()}%…"
                    )
                )
            }
            activeExports.remove(torrentId)
            if (result.isSuccess) {
                markAutoSaved(appContext, torrentId)
                updateExport(
                    torrentId,
                    ExportState(active = false, progress = 1f, statusText = "Saved to Downloads/KiteTorrent")
                )
            } else {
                updateExport(
                    torrentId,
                    ExportState(
                        active = false,
                        progress = 0f,
                        statusText = "Save failed: ${result.exceptionOrNull()?.message}"
                    )
                )
            }
            onDone(result)
        }
        return true
    }

    private fun updateExport(id: String, state: ExportState) {
        _exports.value = _exports.value + (id to state)
    }

    /**
     * Fast 1 MB buffered export into public Downloads/KiteTorrent/ via MediaStore.
     * Guards against path traversal and deletes orphaned IS_PENDING=1 rows on failure.
     */
    fun exportToDownloads(
        context: Context,
        sourcePath: File,
        onProgress: (Float) -> Unit = {}
    ): Result<Uri> = runCatching {
        val sourceFile = resolvePrimaryFile(context, sourcePath)
            ?: error("File not found or outside allowed storage")
        val safeName = sanitizeFileName(sourceFile.name)
        val totalBytes = sourceFile.length().coerceAtLeast(1L)
        val mime = guessMimeType(safeName)
        val buffer = ByteArray(1024 * 1024) // 1 MB buffer for fast multi-GB flash copies

        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(
                MediaStore.Downloads.RELATIVE_PATH,
                "${Environment.DIRECTORY_DOWNLOADS}/KiteTorrent"
            )
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore insert returned null")

        try {
            var copied = 0L
            var lastPct = -1
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        copied += read
                        val pctInt = ((copied * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        if (pctInt != lastPct) {
                            lastPct = pctInt
                            onProgress(copied.toFloat() / totalBytes.toFloat())
                        }
                    }
                }
                out.flush()
            } ?: error("Cannot open output stream for $uri")

            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            val updatedRows = resolver.update(uri, values, null, null)
            if (updatedRows <= 0) {
                error("MediaStore failed to finalize file")
            }
            onProgress(1f)
            uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    /**
     * Opens a downloaded file in the user's preferred app using FileProvider.
     */
    fun openWithExternalApp(context: Context, sourcePath: File): Boolean {
        val file = resolvePrimaryFile(context, sourcePath) ?: return false
        val uri = runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
        }.getOrNull() ?: return false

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

    fun shareFile(context: Context, sourcePath: File): Boolean {
        val file = resolvePrimaryFile(context, sourcePath) ?: return false
        val uri = runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
        }.getOrNull() ?: return false

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = guessMimeType(file.name)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(Intent.createChooser(intent, "Share file"))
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

    private fun resolvePrimaryFile(context: Context, path: File): File? {
        if (!path.exists()) return null
        if (!isInsideAllowedRoots(context, path)) return null
        val target = if (path.isFile) path else path.walkTopDown().firstOrNull { it.isFile } ?: return null
        return if (isInsideAllowedRoots(context, target)) target else null
    }

    private fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
    }
}
