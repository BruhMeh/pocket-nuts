package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.device.CantaPreset
import com.brumeh.pocketnuts.device.DeviceCatalog
import com.brumeh.pocketnuts.device.DeviceInfo
import com.brumeh.pocketnuts.device.HardwareProbe
import com.brumeh.pocketnuts.shell.CommandWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CommandWrapperTest {
    private val m = "__AYA_RC_test__="

    @Test fun parsesExitCodeAndOutput() {
        // Shape measured on the DMG through adb (CRLF from the pty).
        val r = CommandWrapper.parse("ls: /nope: No such file or directory\r\n\r\n${m}1\r\n", m)!!
        assertEquals(1, r.exitCode)
        assertEquals("ls: /nope: No such file or directory", r.output)
    }

    @Test fun outputWithoutTrailingNewline() {
        val r = CommandWrapper.parse("line1\nnoeol\n${m}0\n", m)!!
        assertEquals(0, r.exitCode)
        assertEquals("line1\nnoeol", r.output)
        assertTrue(r.ok)
    }

    @Test fun emptyOutput() {
        val r = CommandWrapper.parse("\n${m}0\n", m)!!
        assertEquals("", r.output)
    }

    @Test fun missingMarkerMeansFailure() {
        assertNull(CommandWrapper.parse("partial output", m))
        val r = CommandWrapper.result("partial output", m, timedOut = true)
        assertEquals(-1, r.exitCode)
        assertFalse(r.ok)
    }

    @Test fun wrapKeepsCommandIntact() {
        val w = CommandWrapper.wrap("sleep 1 &", m)
        assertTrue(w.startsWith("{ sleep 1 &\n}"))
        assertTrue(w.endsWith("echo $m\$__aya_rc"))
    }
}

class HardwareProbeTest {
    @Test fun parsesDmgLikeOutput() {
        val out = """
            cpu|id=0|cpus=0 1 2|gov=walt|hwmin=307200|hwmax=2016000|curmin=307200|curmax=2016000|avail=307200 2016000
            cpu|id=3|cpus=3 4 5 6|gov=walt|hwmin=499200|hwmax=2803200|curmin=499200|curmax=1785600|avail=
            cpu|id=7|cpus=7|gov=walt|hwmin=595200|hwmax=3360000|curmin=595200|curmax=1593600|avail=
            gpu|model=AdrenoA32|freqs=1000000000 860000000 220000000 124800000|max=680000000|maxlvl=6|minlvl=14
        """.trimIndent()
        val hw = HardwareProbe.parse(out)
        assertEquals(listOf(0, 3, 7), hw.cpu.map { it.id })
        assertEquals(listOf(3, 4, 5, 6), hw.cpu[1].cpus)
        assertFalse(hw.cpu[0].isCapped)
        assertTrue(hw.cpu[1].isCapped)
        val gpu = hw.gpu!!
        assertEquals(1_000_000_000L, gpu.frequencies.first())
        assertEquals(6, gpu.maxPwrLevel)
        assertTrue(gpu.isCapped)
    }

    @Test fun gpuCappedByClockWithLevelZero() {
        // What AyaWindow leaves on the Vert: max_pwrlevel 0 but max_gpuclk at 324 MHz.
        val hw = HardwareProbe.parse(
            "gpu|model=Adreno730v3|freqs=900000000 324000000 220000000|max=324000000|maxlvl=0|minlvl=12",
        )
        assertTrue(hw.gpu!!.isCapped)
        assertEquals(1, hw.gpu!!.capLevel)
    }

    @Test fun toleratesUnreadableNode() {
        // scaling_max_freq unreadable -> empty value.
        val hw = HardwareProbe.parse("cpu|id=0|cpus=0|gov=walt|hwmin=1|hwmax=2|curmin=1|curmax=|avail=")
        assertNull(hw.cpu[0].curMax)
        assertFalse(hw.cpu[0].isCapped)
    }
}

class DeviceCatalogTest {
    private val assets = File("src/main/assets")
    private val catalog = DeviceCatalog.parse(File(assets, "devices/devices.json").readText())

    private fun info(device: String, product: String = "", model: String = "x", build: String = "b") = DeviceInfo(
        "AYANEO", "AYANEO", model, device, product, "soc", "14", 34, build,
    )

    @Test fun matchesKnownDevices() {
        assertEquals("pocket_dmg", catalog.find(info("PocketDMG"))?.id)
        assertEquals("pocket_vert", catalog.find(info("pocketvert"))?.id)
        assertEquals("pocket_ds", catalog.find(info("PocketDS", "AYANEO_PocketDS"))?.id)
        assertEquals("pocket_ace", catalog.find(info("PocketACE", "AYANEO_PocketACE"))?.id)
        assertEquals("pocket_evo", catalog.find(info("PocketEVO", "AYANEO_PocketEVO"))?.id)
        assertEquals("konkr_pocket_fit_elite", catalog.find(info("PocketFITElite", "AYANEO_Pocket_FIT_Elite"))?.id)
        assertEquals("konkr_pocket_fit", catalog.find(info("PocketFIT", "AYANEO_Pocket_FIT"))?.id)
        assertEquals("konkr_pocket_block", catalog.find(info("Pocket_Block", "Pocket_Block"))?.id)
        assertEquals("pocket_air", catalog.find(info("AYANEO_Pocket_AIR", "AYANEO_Pocket_AIR"))?.id)
        assertEquals("pocket_micro", catalog.find(info("Pocket_Micro", "Pocket_Micro"))?.id)
        assertEquals("pocket_micro_classic", catalog.find(info("Pocket_Micro_Classic", "Pocket_Micro_Classic"))?.id)
    }

    @Test fun thePlainS2AndTheS2ProAreToldApart() {
        // From a user's report: the S2 (not the Pro) reports PocketS2 / AYANEO_PocketS2.
        val s2 = catalog.find(info("PocketS2", "AYANEO_PocketS2", model = "Pocket S2"))!!
        assertEquals("pocket_s2", s2.id)
        assertEquals("pocket_s2_pro", catalog.find(info("PocketS2Pro", "AYANEO_PocketS2_Pro", model = "Pocket S2 Pro"))?.id)
        // The S2 Pro's preset and fixes, no clocks: Gaming comes from the unit's own mode file.
        val pro = catalog.profiles.single { it.id == "pocket_s2_pro" }
        assertEquals(pro.debloatPreset, s2.debloatPreset)
        assertEquals(pro.fixes, s2.fixes)
        assertTrue(s2.presets.isEmpty())
    }

    @Test fun konkrModelsKeepTheirBrand() {
        // Konkr is an AYANEO sub-brand and its firmware reports "AYANEO" names, but there is no
        // "AYANEO Pocket FIT": both FIT models are Konkr's.
        val konkr = setOf("konkr_pocket_fit", "konkr_pocket_fit_elite", "konkr_pocket_advance", "konkr_pocket_block")
        catalog.profiles.filter { it.id in konkr }.forEach { assertTrue(it.name, it.name.startsWith("Konkr ")) }
        assertEquals(konkr, catalog.profiles.filter { it.id in konkr }.map { it.id }.toSet())
        catalog.profiles.forEach { assertFalse(it.name, it.name.contains("AYANEO Pocket FIT")) }
        assertEquals("pocket_vert", catalog.find(info("other", "AYANEO_PocketVERT"))?.id)
        // Same "GT78-VN" identity, told apart by the firmware name.
        assertEquals("konkr_pocket_advance", catalog.find(info("GT78-VN", "GT78-VN", "GT78-VN", "BW03_20260918"))?.id)
        assertEquals("pocket_air_mini", catalog.find(info("GT78-VN", "GT78-VN", "GT78-VN", "MP40AY2-20260305"))?.id)
        assertNull(catalog.find(info("GT78-VN", "GT78-VN", "GT78-VN", "OTHER_2026")))
        assertNull(catalog.find(info("PocketXYZ")))
        // The Micro 2 reports the generic Qualcomm names (device and product "kona").
        assertEquals("pocket_micro2", catalog.find(info("kona", "kona", model = "AYANEO Pocket MICRO 2"))?.id)
        assertNull(catalog.find(info("kona", "kona", model = "Some other SM8250 phone")))
    }

    @Test fun ghostingFixIsListedForThePanelsThatNeedIt() {
        // Device fixes shows a deviceFix item only when the model's profile lists its id.
        val ghosting = com.brumeh.pocketnuts.optimize.OptimizationCatalog.byId("screen_ghosting")!!
        assertTrue(ghosting.deviceFix)
        assertEquals(listOf("screen_ghosting"), catalog.find(info("PocketSmini", "AYANEO_PocketSmini"))!!.fixes)
        assertTrue("screen_ghosting" in catalog.find(info("GT78-VN", "GT78-VN", "GT78-VN", "MP40AY2-20260305"))!!.fixes)
        // Every fix a profile lists exists in the catalog.
        catalog.profiles.flatMap { it.fixes }.forEach { assertNotNull(it, com.brumeh.pocketnuts.optimize.OptimizationCatalog.byId(it)) }
    }

    @Test fun readsBothCantaFormats() {
        val objects = """{"name":"DMG","apps":[{"packageName":"com.a.b"},{"packageName":"com.c.d"}]}"""
        val strings = """{"name":"KPA","createdDate":1793797753353,"apps":["com.a.b","com.c.d"]}"""
        assertEquals(listOf("com.a.b", "com.c.d"), CantaPreset.parse(objects).apps.map { it.packageName })
        assertEquals(listOf("com.a.b", "com.c.d"), CantaPreset.parse(strings).apps.map { it.packageName })
        assertEquals(1793797753353, CantaPreset.parse(strings).createdDate)
    }

    @Test fun everyProfilePresetExistsAndParses() {
        // Profiles without a preset (Konkr Pocket Advance for now) are allowed.
        catalog.profiles.filter { it.debloatPreset != null }.forEach { p ->
            val path = p.debloatPreset!!
            val preset = CantaPreset.parse(File(assets, path).readText())
            assertTrue("${p.id} preset is empty", preset.apps.isNotEmpty())
        }
    }

    @Test
    fun getpropOutputParses() {
        val props = DeviceInfo.parseGetprop(
            "[ro.product.device]: [PocketACE]\r\n[ro.product.model]: [Pocket ACE]\n[empty]: []\nnoise line\n"
        )
        assertEquals(mapOf("ro.product.device" to "PocketACE", "ro.product.model" to "Pocket ACE", "empty" to ""), props)
    }
}
