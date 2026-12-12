package com.brumeh.pocketnuts

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NoticeTest {
    /** Each bundled font ships with its licence text and is listed in NOTICE. */
    @Test fun everyBundledFontHasItsLicence() {
        val notice = File("../NOTICE").readText()
        for ((font, licence, name) in listOf(
            Triple("inter.ttf", "Inter-OFL.txt", "Inter"),
            Triple("chakra_petch_bold.ttf", "ChakraPetch-OFL.txt", "Chakra Petch"),
        )) {
            assertTrue(font, File("src/main/res/font/$font").exists())
            assertTrue(licence, File("src/main/assets/licenses/$licence").readText().contains("SIL Open Font License"))
            assertTrue("$name missing from NOTICE", "$name font" in notice && licence in notice)
        }
    }
}
