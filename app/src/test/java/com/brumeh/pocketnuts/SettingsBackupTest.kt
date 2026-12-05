package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.backup.OptimizationSettings
import com.brumeh.pocketnuts.backup.SettingsBackup
import com.brumeh.pocketnuts.backup.SettingsFile
import com.brumeh.pocketnuts.tdp.AutoStyle
import com.brumeh.pocketnuts.tdp.ChargeSettings
import com.brumeh.pocketnuts.tdp.ClockCaps
import com.brumeh.pocketnuts.tdp.FanMode
import com.brumeh.pocketnuts.tdp.OverlayMode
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
    fun clockLimitsOnlyOnTheSameModel() {
        val same = SettingsBackup.sanitize(file, "PocketACE", known).performance.games.getValue(witch)
        assertEquals(acePrime, same)
        val other = SettingsBackup.sanitize(file, "PocketS2Pro", known).performance.games.getValue(witch)
        assertEquals(acePrime.copy(cpu = emptyMap(), gpuLevel = null), other)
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
            optimizations = OptimizationSettings(wanted = setOf("animations", "gone_item"), saturation = 9f, blackLevel = 0.5f, contrast = 3f),
        )
        val s = SettingsBackup.sanitize(bad, "PocketACE", known)
        assertEquals(setOf(witch, "org.ppsspp.ppsspp"), s.performance.games.keys)
        assertEquals(90, s.performance.charge.limit)
        assertTrue(s.pcGames.isEmpty())
        assertEquals(setOf("animations"), s.optimizations.wanted)
        assertEquals(1.5f, s.optimizations.saturation)
        assertEquals(0.1f, s.optimizations.blackLevel)
        assertEquals(1.1f, s.optimizations.contrast)
        assertTrue(SettingsBackup.isValidKey(witch))
        assertFalse(SettingsBackup.isValidKey("com.game/a/b.exe"))
    }
}
