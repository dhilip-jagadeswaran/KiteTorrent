package dev.thelinuxdev.kitetorrent.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import dev.thelinuxdev.kitetorrent.data.AppSettings
import dev.thelinuxdev.kitetorrent.data.KiteSettings

/** Wakes up when conditions allow interrupted downloads to continue. */
class ResumeJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        if (!Transfers.hasWanted(this)) return false
        if (Transfers.serviceRunning) {
            schedule(this, AppSettings.state.value, delayMs = WATCHDOG_MS)
            return false
        }
        val block = TransferPolicy.check(this, AppSettings.state.value)
        if (block != null) {
            // VPN or charging isn't covered by job constraints; look again later.
            schedule(this, AppSettings.state.value, delayMs = WATCHDOG_MS, charging = block == Block.BATTERY)
            return false
        }
        if (!Transfers.startService(this)) {
            Notifications.tapToResume(this, "Downloads ready to resume", "Tap to continue your downloads.")
        }
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = true

    companion object {
        private const val JOB_ID = 4201
        const val WATCHDOG_MS = 15 * 60 * 1000L

        fun schedule(context: Context, settings: KiteSettings, delayMs: Long = 30_000L, charging: Boolean = false) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, ResumeJobService::class.java))
                .setRequiredNetworkType(if (settings.wifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
                .setRequiresBatteryNotLow(settings.pauseOnLowBattery)
                .setRequiresCharging(charging)
                .setMinimumLatency(delayMs)
                .setPersisted(true)
                .build()
            runCatching { context.getSystemService(JobScheduler::class.java)?.schedule(job) }
        }

        fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
        }
    }
}
