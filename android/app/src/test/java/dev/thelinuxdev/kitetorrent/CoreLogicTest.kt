package dev.thelinuxdev.kitetorrent

import dev.thelinuxdev.kitetorrent.data.AppSettings
import dev.thelinuxdev.kitetorrent.data.FileExporter
import dev.thelinuxdev.kitetorrent.data.KiteSettings
import dev.thelinuxdev.kitetorrent.service.Scheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.kitetorrent_core.TorrentSnapshot
import uniffi.kitetorrent_core.TorrentState

class CoreLogicTest {
    private fun snap(id: String, state: TorrentState = TorrentState.Paused, checking: Boolean = false) =
        TorrentSnapshot(id, id, state, checking, 100uL, 0uL, 0uL, 0uL, 0uL, 0u, 0u, null, 1u, null, null)

    @Test
    fun queueRunsOldestFirstAndSkipsSeeding() {
        val list = listOf(snap("a"), snap("b"), snap("c"), snap("s", TorrentState.Completed))
        val plan = Scheduler.plan(listOf("c", "s", "a", "b"), list, 2, blocked = false)
        assertEquals(setOf("c", "s", "a"), plan.run)
        assertEquals(setOf("b"), plan.queued)
        assertTrue(Scheduler.plan(listOf("a"), list, 2, blocked = true).run.isEmpty())
        assertEquals(4, Scheduler.plan(list.map { it.id }, list, 0, blocked = false).run.size)
    }

    @Test
    fun checkingTorrentHoldsItsSlot() {
        val plan = Scheduler.plan(listOf("a", "b"), listOf(snap("a", checking = true), snap("b")), 1, blocked = false)
        assertTrue(plan.run.isEmpty())
        assertEquals(setOf("b"), plan.queued)
    }

    @Test
    fun seedingStopsAtLimits() {
        assertFalse(Scheduler.seedLimitReached(100, 100, 1000))
        assertTrue(Scheduler.seedLimitReached(200, 100, 1000))
        assertTrue(Scheduler.seedLimitReached(0, 100, Scheduler.SEED_TIME_LIMIT_MS))
    }

    @Test
    fun fileNamesAreSafe() {
        assertEquals("photoexe.jpg", FileExporter.sanitizeFileName("photo\u202Eexe.jpg"))
        assertEquals("download.bin", FileExporter.sanitizeFileName(".."))
        assertEquals("a_b.txt", FileExporter.sanitizeFileName("a/b.txt"))
        val long = FileExporter.sanitizeFileName("é".repeat(300) + ".mkv")
        assertTrue(long.endsWith(".mkv") && long.toByteArray().size <= 200)
        assertEquals("Album/CD1", FileExporter.exportSubfolder("Album", "CD1/01.flac", true))
        assertEquals("Album/download.bin", FileExporter.exportSubfolder("Album", "../x", true))
        assertEquals("", FileExporter.exportSubfolder("ubuntu.iso", "ubuntu.iso", false))
    }

    @Test
    fun unlimitedIsTheLastSliderStop() {
        assertEquals(AppSettings.LIMIT_STEPS.lastIndex, AppSettings.limitStepIndex(0f))
        assertEquals(0f, AppSettings.LIMIT_STEPS.last())
        assertEquals(0, AppSettings.limitStepIndex(0.05f))
        assertEquals("50 KB/s", AppSettings.formatLimit(0.05f))
    }

    @Test
    fun deviceFontDefaultsToOff() {
        assertFalse(KiteSettings().useDeviceFont)
    }
}
