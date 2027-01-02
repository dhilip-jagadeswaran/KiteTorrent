package dev.thelinuxdev.kitetorrent.service

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import uniffi.kitetorrent_core.TorrentPreview
import uniffi.kitetorrent_core.inspectMagnet
import uniffi.kitetorrent_core.inspectTorrent
import uniffi.kitetorrent_core.maxTorrentBytes

/** An inspected download waiting for the user's confirmation. */
class PendingImport(val preview: TorrentPreview, private val bytes: ByteArray?) {
    fun start() {
        if (bytes != null) Transfers.addTorrent(bytes) else preview.magnetUri?.let { Transfers.addMagnet(it) }
    }
}

/** Reads and validates incoming links and files outside any Activity, so rotation can't drop them. */
object Imports {
    private const val TIMEOUT_MS = 20_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = AtomicBoolean(false)
    private val _pending = MutableStateFlow<PendingImport?>(null)
    val pending: StateFlow<PendingImport?> = _pending.asStateFlow()

    fun clear() {
        _pending.value = null
    }

    fun open(context: Context, uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        if (scheme != "magnet" && scheme != "content") return
        if (_pending.value != null || !busy.compareAndSet(false, true)) {
            Transfers.showMessage("Finish with the current download request first.")
            return
        }
        val app = context.applicationContext
        scope.launch {
            val signal = CancellationSignal()
            val stream = AtomicReference<Closeable?>()
            // Detached so a provider that ignores cancellation can't hold this up.
            val work = scope.async {
                runCatching {
                    if (scheme == "magnet") {
                        PendingImport(inspectMagnet(uri.toString()), null)
                    } else {
                        val bytes = read(app, uri, signal, stream)
                        PendingImport(inspectTorrent(bytes), bytes)
                    }
                }
            }
            val result = withTimeoutOrNull(TIMEOUT_MS) { work.await() }
            val item = result?.getOrNull()
            when {
                result == null -> {
                    Transfers.showMessage("Reading the file took too long. Try again.")
                    scope.launch {
                        runCatching { signal.cancel() }
                        runCatching { stream.get()?.close() }
                    }
                }
                item == null -> Transfers.showMessage(result.exceptionOrNull()?.userMessage("Unable to read this torrent"))
                Transfers.snapshots.value.any { it.id == item.preview.id } ->
                    Transfers.showMessage("This torrent is already in your downloads")
                else -> _pending.value = item
            }
            busy.set(false)
        }
    }

    private fun read(app: Context, uri: Uri, signal: CancellationSignal, open: AtomicReference<Closeable?>): ByteArray {
        val limit = maxTorrentBytes().toInt()
        val fd = app.contentResolver.openAssetFileDescriptor(uri, "r", signal) ?: error("Unable to open file")
        open.set(fd)
        return fd.use {
            fd.createInputStream().use { input ->
                open.set(input)
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    require(out.size() + n <= limit) { "This file is too large to be a .torrent file" }
                    out.write(buf, 0, n)
                }
                require(out.size() > 0) { "Selected file is empty" }
                out.toByteArray()
            }
        }
    }
}
