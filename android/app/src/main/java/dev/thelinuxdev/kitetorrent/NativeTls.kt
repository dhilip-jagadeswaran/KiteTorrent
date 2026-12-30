package dev.thelinuxdev.kitetorrent

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean

object NativeTls {
    private val initialized = AtomicBoolean(false)

    init {
        System.loadLibrary("kitetorrent_core")
    }

    private external fun nativeInit(context: Context): Boolean

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (!initialized.get() && nativeInit(context.applicationContext)) {
            initialized.set(true)
        }
    }
}
