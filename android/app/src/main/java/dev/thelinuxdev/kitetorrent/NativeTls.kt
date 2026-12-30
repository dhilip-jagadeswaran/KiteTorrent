package dev.thelinuxdev.kitetorrent

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean

object NativeTls {
    private val initialized = AtomicBoolean(false)

    init {
        System.loadLibrary("kitetorrent_core")
    }

    private external fun nativeInit(context: Context)

    fun ensureInitialized(context: Context) {
        if (initialized.compareAndSet(false, true)) {
            nativeInit(context.applicationContext)
        }
    }
}
