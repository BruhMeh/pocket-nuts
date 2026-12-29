package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.backup.OptimizationSettings
import com.brumeh.pocketnuts.backup.SettingsBackup
import com.brumeh.pocketnuts.backup.SettingsFile
import com.brumeh.pocketnuts.tdp.AutoStyle
import com.brumeh.pocketnuts.tdp.ChargeSettings
import com.brumeh.pocketnuts.tdp.ClockCaps
import com.brumeh.pocketnuts.tdp.FanMode
import com.brumeh.pocketnuts.tdp.OverlayMode
import com.brumeh.pocketnuts.tdp.OverlayAnchor
import com.brumeh.pocketnuts.tdp.OverlayPosition
import com.brumeh.pocketnuts.tdp.overlaySpot
import com.brumeh.pocketnuts.tdp.TdpSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupTest {
    private val witch = "com.droiddeck.launcher/TheKnightWitch.exe"
    private val acePrime = ClockCaps(cpu = mapOf(7 to 2131200), gpuLevel = 3, autoFps = 60, autoStyle = AutoStyle.AGGRESSIVE, fan = FanMode.AUTO, overlay = OverlayMode.FULL)
    private val file = SettingsFile(
        app = "0.7.0",
        device = "PocketACE",
        performance = TdpSettings(
            enabled = true,
            games = mapOf(witch to acePrime, "org.ppsspp.ppsspp" to ClockCaps(refreshHz = 60)),
            charge = ChargeSettings(enabled = true, limit = 80),
        ),
        pcGames = mapOf(witch to "The Knight Witch"),
        optimizations = OptimizationSettings(wanted = setOf("animations", "gone_item"), saturation = 1.2f),
    )
    private val known = setOf("animations", "standby")

    @Test
    fun roundTripsAndKeepsTheFormatReadable() {
        val text = SettingsBackup.encode(file)
        assertTrue(text.contains("\"format\": \"pocket-nuts-settings\""))
        assertEquals(SettingsBackup.Read.Ok(file), SettingsBackup.decode(text))
    }

    @Test
    fun refusesOtherFilesAndNewerFormats() {
        assertEquals(SettingsBackup.Read.NotSettings, SettingsBackup.decode("{\"hello\": 1}"))
        assertEquals(SettingsBackup.Read.NotSettings, SettingsBackup.decode("not json"))
        val newer = SettingsBackup.encode(file.copy(version = SettingsFile.VERSION + 1))
        assertEquals(SettingsBackup.Read.TooNew, SettingsBackup.decode(newer))
        // A newer app's extra fields do not break an older reader of the same version.
        val extra = SettingsBackup.encode(file).replaceFirst("{", "{\"later\": true,")
        assertTrue(SettingsBackup.decode(extra) is SettingsBackup.Read.Ok)
    }

    @Test
    fun readsVersionOneWithItsCornerAsThePosition() {
        // Written by 0.9.x: version 1, overlay corner, no Mini, no position.
        val v1 = """{"format": "pocket-nuts-settings", "version": 1, "app": "0.9.5", "device": "PocketACE",
            "performance": {"overlay": "COMPACT", "overlayCorner": "BOTTOM_END"}}"""
        val p = (SettingsBackup.decode(v1) as SettingsBackup.Read.Ok).file.performance
        assertEquals(OverlayMode.COMPACT, p.overlay)
        // No size in the file: 100 %.
        assertEquals(100, p.overlayScale)
        assertEquals(OverlayPosition(OverlayAnchor.BOTTOM_END), p.overlayPosition(landscape = true))
        assertEquals(OverlayPosition(OverlayAnchor.BOTTOM_END), p.overlayPosition(landscape = false))
        // No warm tone in older files: nothing to import, so the current one is left alone.
        val o = (SettingsBackup.decode(v1) as SettingsBackup.Read.Ok).file.optimizations
        assertEquals(null to null, o.warmTone to o.warmIntensity)
    }

    @Test
    fun versionTwoKeepsMiniAndThePositionPerOrientation() {
        val spot = OverlayPosition(OverlayAnchor.TOP_END, dx = -0.05f, dy = 0.1f)
        val v2 = file.copy(performance = file.performance.copy(overlay = OverlayMode.MINI, overlayLandscape = spot))
        val text = SettingsBackup.encode(v2)
        assertTrue(text.contains("\"version\": 2"))
        val back = (SettingsBackup.decode(text) as SettingsBackup.Read.Ok).file.performance
        assertEquals(OverlayMode.MINI, back.overlay)
        assertEquals(spot, back.overlayPosition(landscape = true))
        assertEquals(OverlayPosition(OverlayAnchor.TOP_START), back.overlayPosition(landscape = false))
        // A file's size lands inside the range, on a step.
        val sized = { n: Int -> SettingsBackup.sanitize(v2.copy(performance = v2.performance.copy(overlayScale = n)), "PocketACE", known).performance.overlayScale }
        assertEquals(listOf(70, 110, 130), listOf(5, 106, 999).map(sized))
        val roundTrip = SettingsBackup.decode(SettingsBackup.encode(v2.copy(performance = v2.performance.copy(overlayScale = 120)))) as SettingsBackup.Read.Ok
        assertEquals(120, roundTrip.file.performance.overlayScale)
        // A file cannot put the overlay off the screen.
        val far = v2.copy(performance = v2.performance.copy(overlayPortrait = OverlayPosition(dx = 40f, dy = -9f)))
        assertEquals(OverlayPosition(dx = 1f, dy = -1f), SettingsBackup.sanitize(far, "PocketACE", known).performance.overlayPortrait)
    }

    @Test
    fun theDsStartingSpotIsNotInItsBackup() {
        fun reread(p: TdpSettings) = (SettingsBackup.decode(SettingsBackup.encode(file.copy(performance = p))) as SettingsBackup.Read.Ok).file.performance
        val never = reread(TdpSettings(overlay = OverlayMode.FULL))
        assertEquals(OverlayPosition(OverlayAnchor.BOTTOM_END), never.overlaySpot(landscape = true, dual = true))
        assertEquals(OverlayPosition(OverlayAnchor.TOP_START), never.overlaySpot(landscape = true, dual = false))
        // Moved to the top left by hand: it stays there on the DS too.
        val moved = reread(TdpSettings().withOverlayPosition(landscape = true, OverlayPosition()))
        assertEquals(OverlayPosition(OverlayAnchor.TOP_START), moved.overlaySpot(landscape = true, dual = true))
    }

    @Test
    fun clockLimitsOnlyOnTheSameModel() {
        val same = SettingsBackup.sanitize(file, "PocketACE", known).performance.games.getValue(witch)
        assertEquals(acePrime, same)
        val other = SettingsBackup.sanitize(file, "PocketS2Pro", known).performance.games.getValue(witch)
        assertEquals(acePrime.copy(cpu = emptyMap(), gpuLevel = null), other)
    }

    @Test
    fun anotherModelsFileLeavesTheClockLimitsInUse() {
        val mine = ClockCaps(cpu = mapOf(0 to 1_000_000), gpuLevel = 2, autoFps = 30, fan = FanMode.AYANEO)
        val current = TdpSettings(default = mine.copy(gpuLevel = 5), games = mapOf(witch to mine, "com.mine.only" to mine))
        val from = file.copy(performance = file.performance.copy(default = ClockCaps(cpu = mapOf(7 to 1), autoFps = 40)))
        val p = SettingsBackup.sanitize(from, "PocketS2Pro", known, current).performance
        // The limits are this model's, the rest is the file's; a profile without limits here gets none.
        assertEquals(ClockCaps(cpu = mine.cpu, gpuLevel = 5, autoFps = 40), p.default)
        assertEquals(acePrime.copy(cpu = mine.cpu, gpuLevel = 2), p.games.getValue(witch))
        assertEquals(ClockCaps(refreshHz = 60), p.games.getValue("org.ppsspp.ppsspp"))
        assertEquals(from.performance.games.keys, p.games.keys)
        // The same model's file brings its own, also where it has none.
        assertEquals(from.performance, SettingsBackup.sanitize(from, "PocketACE", known, current).performance)
    }

    @Test
    fun dropsWhatTheFileShouldNotSet() {
        val bad = file.copy(
            performance = file.performance.copy(
                games = file.performance.games + mapOf(
                    "../../etc" to ClockCaps(),
                    "com.game/evil\n# game=x" to ClockCaps(),
                    "com.game/" to ClockCaps(),
                ),
                charge = ChargeSettings(limit = 100),
            ),
            pcGames = mapOf(witch to "Two\nlines"),
            optimizations = OptimizationSettings(wanted = setOf("animations", "gone_item"), saturation = 9f, blackLevel = 0.5f, contrast = 3f, warmIntensity = 140),
        )
        val s = SettingsBackup.sanitize(bad, "PocketACE", known)
        assertEquals(setOf(witch, "org.ppsspp.ppsspp"), s.performance.games.keys)
        assertEquals(90, s.performance.charge.limit)
        assertTrue(s.pcGames.isEmpty())
        assertEquals(setOf("animations"), s.optimizations.wanted)
        assertEquals(1.5f, s.optimizations.saturation)
        assertEquals(0.1f, s.optimizations.blackLevel)
        assertEquals(1.1f, s.optimizations.contrast)
        assertEquals(100, s.optimizations.warmIntensity)
        assertTrue(SettingsBackup.isValidKey(witch))
        assertFalse(SettingsBackup.isValidKey("com.game/a/b.exe"))
    }

    @Test fun anOlderFileWithDisableUnneededAppsTurnsOnKeepAllRam() {
        val old = file.copy(optimizations = file.optimizations.copy(wanted = setOf("disable_apps", "animations")))
        val known = setOf("disable_apps", "keep_ram", "animations")
        assertEquals(setOf("disable_apps", "keep_ram", "animations"), SettingsBackup.sanitize(old, "PocketACE", known).optimizations.wanted)
        // A model without the item: it is not in the known ids and stays out.
        assertEquals(setOf("disable_apps", "animations"), SettingsBackup.sanitize(old, "PocketACE", known - "keep_ram").optimizations.wanted)
    }
}
