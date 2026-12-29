package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.debloat.DebloatEntry
import com.brumeh.pocketnuts.debloat.DebloatFilter
import com.brumeh.pocketnuts.debloat.DebloatRepository
import com.brumeh.pocketnuts.debloat.DebloatUiState
import com.brumeh.pocketnuts.debloat.DebloatRules
import com.brumeh.pocketnuts.debloat.PkgGroup
import com.brumeh.pocketnuts.debloat.PkgState
import com.brumeh.pocketnuts.device.CantaPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class DebloatTest {

    @Test fun parsesPackageListsIntoStates() {
        val out = """
            package:com.a.installed
            package:com.a.removed
            package:com.a.disabled
            ---AYA-SEP---
            package:com.a.installed
            package:com.a.disabled
            ---AYA-SEP---
            package:com.a.disabled
        """.trimIndent().replace("\n", "\r\n")
        val lists = DebloatRepository.parseLists(out)
        assertEquals(PkgState.INSTALLED, lists.stateOf("com.a.installed"))
        assertEquals(PkgState.REMOVED, lists.stateOf("com.a.removed"))
        assertEquals(PkgState.DISABLED, lists.stateOf("com.a.disabled"))
        assertEquals(PkgState.ABSENT, lists.stateOf("com.a.missing"))
    }

    @Test fun parsesBatchResultsWithRealPmMessages() {
        // Messages captured on the Pocket Vert.
        val out = "com.x.ok|Success \ncom.x.fail|Failure [not installed for 0] \n"
        val r = DebloatRepository.parseBatch(out, listOf("com.x.ok", "com.x.fail", "com.x.silent")) {
            it.contains("Success")
        }
        assertEquals(listOf(true, false, false), r.map { it.success })
        assertEquals("Failure [not installed for 0]", r[1].message)
        assertEquals("no response", r[2].message)

        val restore = DebloatRepository.parseBatch(
            "com.android.settings|Package com.android.settings installed for user: 0 ",
            listOf("com.android.settings"),
        ) { it.contains("installed for user", ignoreCase = true) }
        assertTrue(restore.single().success)
    }

    @Test fun batchScriptOnlyHoldsPackageNames() {
        val s = DebloatRepository.batchScript("pm uninstall -k --user 0", listOf("com.a.b", "com.c.d"))
        assertTrue(s.startsWith("for p in com.a.b com.c.d; do "))
    }

    @Test fun rejectsInjectedPackageNames() {
        assertTrue(DebloatRules.isValidPackageName("com.google.android.gms"))
        assertTrue(DebloatRules.isValidPackageName("vendor.qti.iwlan"))
        assertFalse(DebloatRules.isValidPackageName("com.a; reboot"))
        assertFalse(DebloatRules.isValidPackageName("com.a\$(id)"))
        assertFalse(DebloatRules.isValidPackageName("android"))
        assertFalse(DebloatRules.isValidPackageName(""))
    }

    @Test fun protectsCriticalAndOwnPackages() {
        assertTrue(DebloatRules.isProtected("com.android.systemui", "com.brumeh.pocketnuts"))
        assertTrue(DebloatRules.isProtected("com.brumeh.pocketnuts", "com.brumeh.pocketnuts"))
        assertFalse(DebloatRules.isProtected("com.android.printspooler", "com.brumeh.pocketnuts"))
    }

    @Test fun sensitivePackagesCarryAWarning() {
        listOf("com.android.captiveportallogin", "com.android.providers.contacts", "com.android.vpndialogs")
            .forEach { assertTrue("$it should warn", DebloatRules.caution(it) != null) }
        assertEquals(null, DebloatRules.caution("com.android.dynsystem"))
    }

    @Test fun keptPackagesAreRestoredButNeverRemoved() {
        val own = "com.brumeh.pocketnuts"
        fun e(pkg: String, state: PkgState) = DebloatEntry(pkg, null, PkgGroup.of(pkg), state, DebloatRules.locked(pkg, own, state))
        val s = DebloatUiState(
            entries = listOf(
                e("com.android.carrierconfig", PkgState.INSTALLED),
                e("com.android.cellbroadcastreceiver", PkgState.REMOVED),
                e("com.google.android.feedback", PkgState.INSTALLED),
            ),
            selected = setOf("com.android.carrierconfig", "com.android.cellbroadcastreceiver"),
        )
        // Installed or disabled: locked like a protected package, out of the card and of a pick.
        assertTrue(s.entries[0].protected && !s.entries[0].actionable)
        assertTrue(DebloatRules.locked("com.android.carrierconfig", own, PkgState.DISABLED))
        assertEquals(listOf("com.google.android.feedback"), s.safeToRemove)
        assertEquals(emptyList<String>(), s.toRemove)
        // Removed before: Restore only.
        assertEquals(listOf("com.android.cellbroadcastreceiver"), s.safeToRestore)
        assertEquals(listOf("com.android.cellbroadcastreceiver"), s.toRestore)
        // The removal itself drops them too; a restore takes them.
        assertEquals(listOf("com.x.y"), DebloatRepository.removable(listOf("com.android.carrierconfig", "com.x.y", "com.android.cellbroadcastreceiver")))
    }

    /** AYANEO's own service disables Wellbeing at boot; removed, that change closes AYANEO's home. */
    @Test fun presetsWithWellbeingNeverRemoveIt() {
        val pkg = "com.google.android.apps.wellbeing"
        val presets = File("src/main/assets/debloat").listFiles()!!
            .map { f -> CantaPreset.parse(f.readText()).apps.map { it.packageName } }.filter { pkg in it }
        assertTrue(presets.isNotEmpty())
        presets.forEach { apps ->
            val entries = apps.map {
                DebloatEntry(it, null, PkgGroup.of(it), PkgState.INSTALLED, DebloatRules.locked(it, "com.brumeh.pocketnuts", PkgState.INSTALLED), DebloatRules.caution(it))
            }
            val s = DebloatUiState(entries = entries, selected = apps.toSet())
            assertTrue(s.safeToRemove.isNotEmpty())
            assertFalse(pkg in s.safeToRemove)
            assertFalse(pkg in s.toRemove)
            assertFalse(pkg in DebloatRepository.removable(apps))
        }
    }

    /** Removed by an older version: Android's own lists say so, the app keeps no history of removals. */
    @Test fun removedWellbeingIsRestorableFromTheSystemListsAlone() {
        val pkg = "com.google.android.apps.wellbeing"
        val sep = "---AYA-SEP---"
        // AYANEO's service disabled it while removed: Android may list it as disabled too.
        val lists = DebloatRepository.parseLists("package:com.a.b\npackage:$pkg\n$sep\npackage:com.a.b\n$sep\npackage:$pkg")
        val state = lists.stateOf(pkg)
        assertEquals(PkgState.REMOVED, state)
        val s = DebloatUiState(
            entries = listOf(DebloatEntry(pkg, null, PkgGroup.of(pkg), state, DebloatRules.locked(pkg, "com.brumeh.pocketnuts", state), DebloatRules.caution(pkg))),
            selected = setOf(pkg),
        )
        assertEquals(listOf(pkg), s.safeToRestore) // Restore all
        assertEquals(listOf(pkg), s.toRestore) // picked in the list
    }

    @Test fun theCardRemovesOnlyAppsWithoutSideEffects() {
        fun e(pkg: String, state: PkgState, caution: Int? = null, protected: Boolean = false) =
            DebloatEntry(pkg, null, PkgGroup.of(pkg), state, protected, caution)
        val s = DebloatUiState(
            entries = listOf(
                e("com.google.android.feedback", PkgState.INSTALLED),
                e("com.google.android.apps.photos", PkgState.REMOVED),
                e("com.android.captiveportallogin", PkgState.INSTALLED, R.string.caution_captive),
                e("com.android.providers.contacts", PkgState.INSTALLED, R.string.caution_contacts),
                e("com.android.systemui", PkgState.INSTALLED, protected = true),
                e("com.qualcomm.absent", PkgState.ABSENT),
            ),
        )
        assertEquals(listOf("com.google.android.feedback", "com.google.android.apps.photos"), s.safe.map { it.packageName })
        assertEquals(listOf("com.google.android.feedback"), s.safeToRemove)
        assertEquals(listOf("com.google.android.apps.photos"), s.safeToRestore)
        assertEquals(2, s.cautionCount)
        assertEquals(6, s.count(DebloatFilter.ALL))
        assertEquals(2, s.count(DebloatFilter.CAUTION))
        assertEquals(3, s.count(DebloatFilter.SAFE)) // the absent one too, not the protected one
        assertEquals(1, s.count(DebloatFilter.REMOVED))
        // Picking an app with a side effect is what makes Remove ask in place.
        val picked = s.copy(selected = setOf("com.google.android.feedback", "com.android.captiveportallogin"))
        assertEquals(1, picked.toRemoveWithCaution)
        assertEquals(2, picked.toRemove.size)
    }

    @Test fun groupsByVendor() {
        assertEquals(PkgGroup.GOOGLE, PkgGroup.of("com.google.android.gms"))
        assertEquals(PkgGroup.GOOGLE, PkgGroup.of("com.android.vending"))
        assertEquals(PkgGroup.QUALCOMM, PkgGroup.of("vendor.qti.iwlan"))
        assertEquals(PkgGroup.QUALCOMM, PkgGroup.of("com.qti.powermodule"))
        assertEquals(PkgGroup.AYANEO, PkgGroup.of("com.ayaneo.update"))
        assertEquals(PkgGroup.ANDROID, PkgGroup.of("com.android.printspooler"))
        assertEquals(PkgGroup.OTHER, PkgGroup.of("com.focaltech.ft_tool"))
    }
}

/** English is the default; every string must also exist in Portuguese, with the same placeholders. */
class TranslationsTest {
    private fun load(path: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path))
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) }
            .filter { it.attributes.getNamedItem("translatable")?.nodeValue != "false" }
            .associate { it.attributes.getNamedItem("name").nodeValue to it.textContent }
    }

    private fun placeholders(s: String) = Regex("%\\d\\$[sd]").findAll(s).map { it.value }.sorted().toList()

    @Test fun translationsMatchEnglish() {
        val en = load("src/main/res/values/strings.xml")
        for (lang in listOf("pt", "es")) {
            val t = load("src/main/res/values-$lang/strings.xml")
            assertEquals("missing in $lang", emptySet<String>(), en.keys - t.keys)
            assertEquals("only in $lang", emptySet<String>(), t.keys - en.keys)
            en.forEach { (k, v) -> assertEquals("placeholders of $k in $lang", placeholders(v), placeholders(t.getValue(k))) }
        }
    }

    /** Android silently drops unescaped double quotes from string resources. */
    @Test fun noUnescapedQuotes() {
        listOf("values", "values-pt", "values-es").map { "src/main/res/$it/strings.xml" }.forEach { path ->
            Regex("<(string|item)[^>]*>(.*?)</(string|item)>").findAll(File(path).readText()).forEach { m ->
                // A quote pair around the whole value is aapt's way to keep its spaces.
                val text = m.groupValues[2].removeSurrounding("\"")
                val bad = Regex("(?<!\\\\)\"").containsMatchIn(text)
                assertFalse("unescaped quote in $path: $text", bad)
            }
        }
    }

    @Test fun pluralsExistInBothLanguages() {
        fun plurals(path: String): Set<String> {
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path))
                .getElementsByTagName("plurals")
            return (0 until nodes.length).map { nodes.item(it).attributes.getNamedItem("name").nodeValue }.toSet()
        }
        assertEquals(plurals("src/main/res/values/strings.xml"), plurals("src/main/res/values-pt/strings.xml"))
        assertEquals(plurals("src/main/res/values/strings.xml"), plurals("src/main/res/values-es/strings.xml"))
    }
}
