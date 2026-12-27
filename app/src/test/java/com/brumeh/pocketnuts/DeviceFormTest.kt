package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.device.DeviceCatalog
import com.brumeh.pocketnuts.device.DeviceForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeviceFormTest {
    @Test fun guessesFromThePanels() {
        assertEquals(DeviceForm.DUAL, DeviceForm.guess(2, 1920, 1080))
        assertEquals(DeviceForm.WIDE, DeviceForm.guess(1, 2560, 1440)) // S2 reports its panel as 1440x2560
        assertEquals(DeviceForm.SQUARE, DeviceForm.guess(1, 1280, 960))
        assertEquals(DeviceForm.SQUARE, DeviceForm.guess(1, 960, 640))
    }

    @Test fun everyProfileHasAForm() {
        val catalog = DeviceCatalog.parse(File("src/main/assets/devices/devices.json").readText())
        assertTrue(catalog.profiles.all { it.form != null })
        assertEquals(DeviceForm.VERTICAL, catalog.profiles.single { it.id == "pocket_dmg" }.form)
        assertEquals(DeviceForm.DUAL, catalog.profiles.single { it.id == "pocket_ds" }.form)
    }

    @Test fun thePanelFieldIsSharedButChangesNothingHere() {
        val text = File("src/main/assets/devices/devices.json").readText()
        val catalog = DeviceCatalog.parse(text)
        assertEquals(18, catalog.profiles.size)
        // Every profile carries "panel" for Pocket Bolts; this app ignores it.
        assertEquals(18, Regex("\"panel\": \"(oled|lcd)\"").findAll(text).count())
        assertEquals(DeviceCatalog.parse(text.replace(Regex("\\s*\"panel\": \"\\w+\","), "")), catalog)
    }
}
