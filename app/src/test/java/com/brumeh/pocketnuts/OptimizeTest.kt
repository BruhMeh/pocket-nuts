package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.optimize.ABSENT
import com.brumeh.pocketnuts.optimize.AppOpTweak
import com.brumeh.pocketnuts.optimize.ControllerPinTweak
import com.brumeh.pocketnuts.optimize.DeviceCaps
import com.brumeh.pocketnuts.optimize.AyaEqualizerTweak
import com.brumeh.pocketnuts.optimize.DisableAppTweak
import com.brumeh.pocketnuts.optimize.UninstallAppTweak
import com.brumeh.pocketnuts.optimize.ItemStatus
import com.brumeh.pocketnuts.optimize.OptimizationCatalog
import com.brumeh.pocketnuts.optimize.OptimizationRepository
import com.brumeh.pocketnuts.optimize.OverlayTweak
import com.brumeh.pocketnuts.optimize.PropTweak
import com.brumeh.pocketnuts.optimize.SettingTweak
import com.brumeh.pocketnuts.optimize.StandbyBucketTweak
import com.brumeh.pocketnuts.optimize.sq
import org.junit.Assert.assertEquals
import com.brumeh.pocketnuts.optimize.DisplayState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class TweakTest {
    @Test fun onlyTheButtonLayoutJustReadIsSentBack() {
        fun set(reply: String?) = com.brumeh.pocketnuts.optimize.ButtonSettings.setBack(reply)
        for (v in listOf("STANDARD", "JAPAN"))
            assertEquals("pocketnuts:msg_type_controller:com_set_abxy_mode:$v", set("msg_type_controller:com_get_abxy_mode:$v"))
        // Empty, unknown, cut short, or the answer to something else: nothing is sent.
        for (r in listOf(
            null, "", "STANDARD", "msg_type_register:17020303", "msg_type_controller:com_get_abxy_mode:", "msg_type_controller:com_get_abxy_mode:null",
            "msg_type_controller:com_get_abxy_mode:STANDARD:1", "msg_type_controller:com_set_abxy_mode:STANDARD",
            "msg_type_fan:com_get_abxy_mode:STANDARD",
        )) assertNull(r, set(r))
    }


    @Test fun parsesAppOpLinesSeenOnDevice() {
        assertEquals("ignore", AppOpTweak.parseMode("RUN_IN_BACKGROUND: ignore"))
        assertEquals("allow", AppOpTweak.parseMode("FINE_LOCATION: allow; time=+508d13h45m19s236ms ago"))
        assertEquals("default", AppOpTweak.parseMode("No operations."))
        assertNull(AppOpTweak.parseMode("Error: No UID for com.ayaneo.update in user 0"))
    }

    @Test fun appOpUndoRestoresSnapshotOrDefault() {
        val t = AppOpTweak("com.google.android.gms", "FINE_LOCATION", "ignore")
        assertTrue(t.isApplied("FINE_LOCATION: ignore; time=+1s ago"))
        assertFalse(t.isApplied("FINE_LOCATION: allow"))
        assertEquals("cmd appops set com.google.android.gms FINE_LOCATION allow", t.undoCmd("FINE_LOCATION: allow; time=+1d ago"))
        assertEquals("cmd appops set com.google.android.gms FINE_LOCATION default", t.undoCmd(null))
        assertEquals("cmd appops set com.google.android.gms FINE_LOCATION default", t.undoCmd("garbage"))
    }

    @Test fun settingUndoDeletesWhenThereWasNoValue() {
        val t = SettingTweak("global", "captive_portal_mode", "2")
        assertEquals("settings delete global captive_portal_mode", t.undoCmd("null"))
        assertEquals("settings delete global captive_portal_mode", t.undoCmd(null))
        assertEquals("settings put global captive_portal_mode '1'", t.undoCmd("1"))
    }

    @Test fun quotesValuesWithSpecialCharacters() {
        val t = SettingTweak("global", "alarm_manager_constants", "a=1,b=2")
        assertEquals("settings put global alarm_manager_constants 'a=1,b=2'", t.applyCmd())
        assertEquals("'it'\\''s'", sq("it's"))
    }

    @Test fun bucketUndoMapsNumbersBackToNames() {
        val t = StandbyBucketTweak("com.android.vending")
        assertTrue(t.isApplied("45"))
        assertFalse(t.isApplied("10"))
        assertEquals("am set-standby-bucket com.android.vending frequent", t.undoCmd("30"))
        assertEquals("am set-standby-bucket com.android.vending active", t.undoCmd(null))
        // exempt cannot be set from the shell.
        assertEquals("am set-standby-bucket com.android.vending active", t.undoCmd("5"))
    }

    @Test fun disableUndoReenables() {
        assertEquals("pm enable --user 0 com.android.bips", DisableAppTweak("com.android.bips").undoCmd("0"))
    }

    @Test fun alreadyAppliedTweaksGetNoSnapshotSoUndoGoesToStock() {
        // Animations already set and bips already disabled before the app.
        val anim = SettingTweak("global", "window_animation_scale", "0.5")
        val bips = DisableAppTweak("com.android.bips")
        val ota = SettingTweak("global", "ota_disable_automatic_update", "1")
        val values = mapOf(anim.key to "0.5", bips.key to "1", ota.key to "null")
        val snap = OptimizationRepository.newSnapshots(listOf(anim, bips, ota), values, existing = emptySet())
        assertEquals(mapOf(ota.key to "null"), snap)
        // A snapshot taken earlier is never overwritten.
        assertEquals(emptyMap<String, String>(), OptimizationRepository.newSnapshots(listOf(ota), values, setOf(ota.key)))
        assertEquals("settings delete global window_animation_scale", anim.undoCmd(snap[anim.key]))
    }

    @Test fun propUndoRestoresEmptyValue() {
        assertEquals("setprop sys.use_fifo_ui ''", PropTweak("sys.use_fifo_ui", "1").undoCmd(""))
    }
}

class OptimizationRepositoryTest {
    private val gmsItem = OptimizationCatalog.byId("restrict_google_background")!!

    @Test fun statusScriptGatesPackageTweaks() {
        val script = OptimizationRepository.statusScript(gmsItem.tweaks, 34)
        assertTrue(script.startsWith("I=\$(pm list packages --user 0)\nU=\$(pm list packages -u --user 0)\nD="))
        assertTrue(script.contains("grep -qx package:com.ayaneo.update; then"))
        assertTrue(script.contains("echo \"1|$ABSENT\""))
    }

    @Test fun statusIgnoresAbsentPackages() {
        // What the DMG reports: GMS restricted from background but back in bucket 10, no AYANEO updater.
        val output = gmsItem.tweaks.mapIndexed { i, t ->
            val v = when {
                t.pkg == "com.ayaneo.update" -> ABSENT
                t is AppOpTweak -> "RUN_IN_BACKGROUND: ignore"
                t.pkg == "com.google.android.gms" -> "10"
                else -> "45"
            }
            "$i|$v"
        }.joinToString("\r\n")
        val values = OptimizationRepository.parseStatus(output, gmsItem.tweaks)
        assertEquals(ItemStatus.PARTIAL, OptimizationRepository.statusOf(gmsItem, values))

        val allGood = values.mapValues { (k, v) -> if (k == "bucket:com.google.android.gms") "45" else v }
        assertEquals(ItemStatus.APPLIED, OptimizationRepository.statusOf(gmsItem, allGood))

        val noneThere = values.mapValues { ABSENT }
        assertEquals(ItemStatus.UNAVAILABLE, OptimizationRepository.statusOf(gmsItem, noneThere))
    }

    @Test fun catalogKeysAreUnique() {
        val ids = OptimizationCatalog.items.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        // A tweak in two items would share one snapshot: undoing one item would lose the other's.
        val keys = OptimizationCatalog.items.flatMap { it.tweaks }.map { it.key }
        assertEquals(keys.groupBy { it }.filter { it.value.size > 1 }.keys, emptySet<String>())
    }

    @Test fun qualcommsMemoryPowerSaverHasItsOwnItemAndIsUninstalledForTheUser() {
        val key = "uninstall:${OptimizationCatalog.PASR}"
        val owners = OptimizationCatalog.items.filter { item -> item.tweaks.any { it.key == key } }.map { it.id }
        assertEquals(listOf("keep_ram"), owners)
        val item = OptimizationCatalog.byId("keep_ram")!!
        // Read against the packages of user 0: 0 = uninstalled for the user (on), 1 = installed (off).
        assertEquals(ItemStatus.APPLIED, OptimizationRepository.statusOf(item, mapOf(key to "0")))
        assertEquals(ItemStatus.NOT_APPLIED, OptimizationRepository.statusOf(item, mapOf(key to "1")))
        // Not on this model at all: the item is left out.
        assertEquals(ItemStatus.UNAVAILABLE, OptimizationRepository.statusOf(item, mapOf(key to ABSENT)))
    }

    @Test fun whoWantedDisableUnneededAppsKeepsTheMemoryPowerSaverOff() {
        assertEquals(setOf("disable_apps", "telemetry", "keep_ram"), OptimizationRepository.migrateWanted(setOf("disable_apps", "telemetry")))
        assertEquals(setOf("telemetry"), OptimizationRepository.migrateWanted(setOf("telemetry")))
        assertEquals(setOf("disable_apps", "keep_ram"), OptimizationRepository.migrateWanted(setOf("disable_apps", "keep_ram")))
        assertTrue(OptimizationCatalog.byId("keep_ram") != null && OptimizationCatalog.byId("disable_apps") != null)
    }

    @Test fun aWantedTelephonyItemIsReappliedWithTheUninstallTweak() {
        // Applied with the older disable-user: the persistent apps read installed (1), so the item is
        // partial and the boot re-apply (which re-applies wanted items not fully applied) runs it again.
        val item = OptimizationCatalog.byId("telephony_services")!!
        val values = item.tweaks.associate { it.key to when (it) { is SettingTweak -> "0"; is UninstallAppTweak -> "1"; else -> "1" } }
        assertEquals(ItemStatus.PARTIAL, OptimizationRepository.statusOf(item, values, DeviceCaps(hasTelephony = false)))
    }

    @Test fun persistentVendorAppsAreUninstalledForTheUserAndTheRestDisabled() {
        val tweaks = OptimizationCatalog.items.flatMap { it.tweaks }
        val uninstalled = tweaks.filterIsInstance<UninstallAppTweak>().map { it.app }.toSet()
        assertEquals(OptimizationCatalog.persistentApps, uninstalled)
        assertTrue(tweaks.filterIsInstance<DisableAppTweak>().none { it.pkg in OptimizationCatalog.persistentApps })
    }

    @Test fun uninstallTweakUndoesOnlyWhatItRemoved() {
        val t = UninstallAppTweak("com.qti.pasrservice")
        assertTrue(t.applyCmd().startsWith("pm uninstall -k --user 0 com.qti.pasrservice || "))
        // Installed before the first apply: put back and enabled.
        assertEquals("cmd package install-existing com.qti.pasrservice >/dev/null; pm enable --user 0 com.qti.pasrservice", t.undoCmd("1"))
        // Already uninstalled (Debloat, or by hand): undo puts it back only when its shared uid needs it.
        assertTrue(t.undoCmd(null).startsWith("I=\$(pm list packages --user 0); UU=\$(pm list packages -U -u --user 0); if {"))
        assertEquals(t.undoCmd(null), t.undoCmd("0"))
        // Present on the device even once uninstalled for the user, so the item stays listed.
        assertTrue("\$U" in t.readCmd() && ABSENT in t.readCmd())
        val status = OptimizationRepository.statusScript(listOf(t), 34)
        assertTrue("U=\$(pm list packages -u --user 0)" in status && "UU=\$(pm list packages -U -u --user 0)" in status)
        assertEquals(null, t.pkg)
    }

    @Test fun removingAnAppAlreadyGoneIsDoneAndARefusalIsNot() {
        assumeTrue("needs sh", runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false))
        // pm stands in for the package manager: how its uninstall ends, and what its list then says.
        fun ok(uninstall: String, list: String): Boolean {
            val f = java.io.File.createTempFile("gone", ".sh").apply {
                writeText("pm() { case \"\$1\" in uninstall) $uninstall;; list) $list;; esac; }\n" + UninstallAppTweak("com.qti.dpmserviceapp").applyCmd() + "\n")
            }
            val p = ProcessBuilder("sh", f.path).redirectErrorStream(true).start()
            p.inputStream.readBytes()
            return (p.waitFor() == 0).also { f.delete() }
        }
        val without = "printf 'package:android\\npackage:com.qti.dpmserviceapp.other\\n'"
        val with = "printf 'package:android\\npackage:com.qti.dpmserviceapp\\n'"
        assertTrue("removed", ok("echo Success", without))
        assertTrue("already gone", ok("echo 'Failure [not installed for 0]'; return 1", without))
        assertFalse("refused", ok("echo 'Failure [DELETE_FAILED_INTERNAL_ERROR]'; return 1", with))
        // No package manager to ask: a failure, also when its empty answer comes without an error.
        assertFalse("pm down", ok("return 20", "return 20"))
        assertFalse("empty list", ok("return 1", ":"))
    }

    @Test fun cneGoesWithTheCertificateServerOnlyWithRootNeverKilledAndWritten() {
        val t = com.brumeh.pocketnuts.optimize.QtiDataServicesTweak
        val item = OptimizationCatalog.byId("connectivity_engine")!!
        assertEquals(listOf<com.brumeh.pocketnuts.optimize.Tweak>(t), item.tweaks)
        assertTrue(item.needsReboot)
        // Same key as the old uninstall tweak: snapshots taken before carry over.
        assertEquals("uninstall:com.qualcomm.qti.cne", t.key)
        val apply = t.applyCmd()
        // Never a kill: a killed persistent process with one member gone came back into a crash loop.
        for (cmd in listOf(apply, t.undoCmd(null), t.undoCmd("pair 1 1 1"), t.readCmd())) {
            assertFalse(cmd, Regex("\\bkill\\b|am force-stop|pm hide|pm suspend").containsMatchIn(cmd))
        }
        // Root and no other persistent member first; CNE disabled before either uninstall; then the wait for the file.
        val steps = listOf(
            t.ROOT + " || exit 1", "&& exit 1", "pm disable-user --user 0 com.qualcomm.qti.cne",
            "pm uninstall -k --user 0 vendor.qti.hardware.cacert.server", "pm uninstall -k --user 0 com.qualcomm.qti.cne",
            "abx2xml /data/system/users/0/package-restrictions.xml", "else pm uninstall -k --user 0 com.qualcomm.qti.cne",
        )
        val at = steps.map { apply.indexOf(it) }
        assertTrue(at.toString(), at.none { it < 0 } && at == at.sorted())
        assertTrue("grep -c 'inst=\"false\"')\" = 2 ]" in apply)
        // Undo: server, then CNE, then CNE's earlier state, then the wait (both back: 0 left uninstalled).
        val undo = t.undoCmd("pair 1 1 1")
        val back = listOf("install-existing vendor.qti.hardware.cacert.server", "install-existing com.qualcomm.qti.cne",
            "pm disable-user --user 0 com.qualcomm.qti.cne", "= 0 ]")
        assertEquals(back.map { undo.indexOf(it) }.sorted(), back.map { undo.indexOf(it) })
        assertTrue(back.none { undo.indexOf(it) < 0 })
        // CNE enabled before: enabled again; no snapshot: both back, CNE enabled.
        assertTrue("pm enable --user 0 com.qualcomm.qti.cne" in t.undoCmd("pair 1 1 0"))
        assertTrue("install-existing vendor.qti.hardware.cacert.server" in t.undoCmd(null) && "pm enable --user 0" in t.undoCmd(null))
        // Server already out at the first apply: CNE still comes back (CNE out with the server in is the crash case).
        val serverOut = t.undoCmd("pair 1 0 1")
        assertTrue("install-existing vendor.qti.hardware.cacert.server" !in serverOut && "install-existing com.qualcomm.qti.cne" in serverOut)
        assertTrue("= 1 ]" in serverOut)
        // Undo also waits for CNE's state, which is written about 10 s after install-existing.
        assertTrue("grep -q 'enabled=\"3\"'" in undo)
        assertTrue("! echo \"\$r\" | grep 'name=\"com.qualcomm.qti.cne\"' | grep -q 'enabled=\"[23]\"'" in t.undoCmd("pair 1 1 0"))

        org.junit.Assume.assumeTrue("needs sh", runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false))
        fun sh(script: String): String {
            val f = java.io.File.createTempFile("cne", ".sh").apply { writeText(script) }
            return ProcessBuilder("sh", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim().also { f.delete() }
        }
        for (cmd in listOf(apply, undo, serverOut, t.readCmd())) assertEquals("", sh("set -n\n$cmd"))
        // dumpsys stands in for the package flags of other members.
        fun read(root: Boolean, cne: Boolean, cacert: Boolean, partner: Boolean = true, disabled: Boolean = true, iwlan: String? = null): String {
            val uids = listOf("com.qualcomm.qti.cne" to 10065) +
                (if (partner) listOf("vendor.qti.hardware.cacert.server" to 10065) else emptyList()) +
                (if (iwlan != null) listOf("vendor.qti.iwlan" to 10065) else emptyList())
            val installed = listOfNotNull("com.qualcomm.qti.cne".takeIf { cne }, "vendor.qti.hardware.cacert.server".takeIf { cacert && partner }, "vendor.qti.iwlan".takeIf { iwlan != null })
            return sh(
                "dumpsys() { echo '    flags=[ SYSTEM HAS_CODE${iwlan.orEmpty()} ]'; }\n" +
                    "U='" + uids.joinToString("\n") { "package:" + it.first } + "'\n" +
                    "UU='" + uids.joinToString("\n") { "package:${it.first} uid:${it.second}" } + "'\n" +
                    "I='" + installed.joinToString("\n") { "package:$it" } + "'\n" +
                    "D='" + (if (disabled && cne) "package:com.qualcomm.qti.cne" else "") + "'\n" +
                    t.readCmd().replace(t.ROOT, if (root) "true" else "false"),
            )
        }
        val status = { v: String -> OptimizationRepository.statusOf(item, mapOf(t.key to v), DeviceCaps(hasTelephony = false)) }
        // Root, both installed (Pocket S, S2 Pro): offered, not applied; applied once both are gone.
        assertEquals("pair 1 1 1", read(root = true, cne = true, cacert = true))
        assertEquals(ItemStatus.NOT_APPLIED, status("pair 1 1 1"))
        assertEquals(ItemStatus.APPLIED, status(read(root = true, cne = false, cacert = false)))
        // Half states (a reboot before the write, the S mini after its crash): not applied.
        assertEquals(ItemStatus.NOT_APPLIED, status(read(root = true, cne = true, cacert = false)))
        assertEquals(ItemStatus.NOT_APPLIED, status(read(root = true, cne = false, cacert = true)))
        // vendor.qti.iwlan installed is fine (not persistent); a persistent third member is refused.
        assertEquals("pair 1 1 1", read(root = true, cne = true, cacert = true, iwlan = ""))
        assertEquals("shared", read(root = true, cne = true, cacert = true, iwlan = " PERSISTENT"))
        // No root: refused while installed; once gone it reads applied, and switching it off restores it.
        assertEquals("shared", read(root = false, cne = true, cacert = true))
        assertEquals(ItemStatus.UNAVAILABLE, status("shared"))
        assertEquals("0", read(root = false, cne = false, cacert = true))
        // No partner on the device: the plain uninstall, as before.
        assertEquals("1", read(root = true, cne = true, cacert = false, partner = false))
    }

    @Test fun anAppSharingItsUidWithAnInstalledAppIsNeverUninstalled() {
        org.junit.Assume.assumeTrue("needs sh", runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false))
        fun sh(script: String): String {
            val f = java.io.File.createTempFile("uninst", ".sh").apply { writeText(script) }
            return ProcessBuilder("sh", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim().also { f.delete() }
        }
        val cne = UninstallAppTweak("com.qualcomm.qti.cne")
        val uce = UninstallAppTweak("com.qualcomm.qti.uceShimService")
        // Pocket S / S mini: CNE shares an app uid with the persistent cacert server; uceShimService
        // shares android.uid.phone with the phone app.
        fun lists(cneIn: Boolean, cacertIn: Boolean, uceIn: Boolean) = buildString {
            val all = listOf("com.qualcomm.qti.cne" to 10065, "vendor.qti.hardware.cacert.server" to 10065,
                "com.qualcomm.qti.uceShimService" to 1001, "com.android.phone" to 1001, "com.other" to 10070)
            val installed = mapOf("com.qualcomm.qti.cne" to cneIn, "vendor.qti.hardware.cacert.server" to cacertIn,
                "com.qualcomm.qti.uceShimService" to uceIn, "com.android.phone" to true, "com.other" to true)
            appendLine("U='" + all.joinToString("\n") { "package:" + it.first } + "'")
            appendLine("UU='" + all.joinToString("\n") { "package:${it.first} uid:${it.second}" } + "'")
            appendLine("I='" + installed.filterValues { it }.keys.joinToString("\n") { "package:$it" } + "'")
        }
        fun read(t: UninstallAppTweak, cneIn: Boolean, cacertIn: Boolean = true, uceIn: Boolean = true) =
            sh(lists(cneIn, cacertIn, uceIn) + t.readCmd())
        // Installed next to the cacert server: not applicable, never offered.
        assertEquals("shared", read(cne, cneIn = true))
        assertTrue(cne.isNotApplicable("shared"))
        // Already uninstalled there (the S mini): reads applied, so turning the item off restores it.
        assertEquals("0", read(cne, cneIn = false))
        // Alone in its uid: as before.
        assertEquals("1", read(cne, cneIn = true, cacertIn = false))
        // System shared uid: as before, it can be uninstalled.
        assertEquals("1", read(uce, cneIn = true))
        assertEquals("0", read(uce, cneIn = true, uceIn = false))
        // Undo without a snapshot: puts CNE back while the cacert server is installed, nothing otherwise.
        // pm and cmd stand in for the package manager; the lists are the ones above.
        fun undo(t: UninstallAppTweak, cacertIn: Boolean) = sh(
            lists(cneIn = false, cacertIn = cacertIn, uceIn = false).replace("UU=", "PU=").replace("\nI=", "\nPI=") +
                "pm() { case \"\$*\" in *-U*) echo \"\$PU\";; *enable*) echo \"pm \$*\";; *) echo \"\$PI\";; esac; }\n" +
                "cmd() { echo \"cmd \$*\" >&2; }\n" + t.undoCmd(null),
        )
        assertEquals(
            "cmd package install-existing com.qualcomm.qti.cne\npm enable --user 0 com.qualcomm.qti.cne",
            undo(cne, cacertIn = true),
        )
        assertEquals("", undo(cne, cacertIn = false))
        assertEquals("", undo(uce, cacertIn = true))
    }

    @Test fun theEqualizerFixShowsOnTestedVersionsAndStaysListedOnceOn() {
        val sh = runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false)
        org.junit.Assume.assumeTrue("needs sh", sh)
        fun read(setting: String, version: String, system: String): String {
            // From a file: on Windows the JVM breaks the quotes of a `sh -c` argument.
            val f = java.io.File.createTempFile("ayaeq", ".sh").apply {
                writeText("settings() { echo '$setting'; }\ndumpsys() { printf '    versionCode=1\\n    versionName=$version\\nHidden system packages:\\n    versionName=$system\\n'; }\n${AyaEqualizerTweak.readCmd()}\n")
            }
            return ProcessBuilder("sh", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim().also { f.delete() }
        }
        val item = OptimizationCatalog.byId("aya_equalizer")!!
        fun status(setting: String, version: String, system: String = "1.5.40") =
            OptimizationRepository.statusOf(item, mapOf(AyaEqualizerTweak.key to read(setting, version, system)))
        assertEquals(ItemStatus.NOT_APPLIED, status("null", "1.5.66"))
        assertEquals(ItemStatus.APPLIED, status("0", "1.5.66"))
        assertEquals(ItemStatus.NOT_APPLIED, status("null", "1.5.58", system = "1.5.26"))
        assertEquals(ItemStatus.UNAVAILABLE, status("null", "1.5.26"))
        // Updated past it: the older version left in the system image does not count.
        assertEquals(ItemStatus.UNAVAILABLE, status("null", "1.5.110", system = "1.5.66"))
        // Not tested: not offered. A dot is a dot, and 1.5.660 is another version.
        assertEquals(ItemStatus.UNAVAILABLE, status("null", "1.5.99"))
        assertEquals(ItemStatus.UNAVAILABLE, status("null", "1.5.660"))
        // AyaWindow updated with the fix on: still listed, so it can be undone.
        assertEquals(ItemStatus.APPLIED, status("0", "1.5.110"))
        // Undo removes the row it created; only that setting is ever written.
        assertEquals("settings delete system ayaneo/setting/equalizer_enabled", AyaEqualizerTweak.undoCmd("null"))
        assertEquals("settings put system ayaneo/setting/equalizer_enabled '0'", AyaEqualizerTweak.applyCmd())
    }

    @Test fun telephonyItemsOnlyOnWifiOnlyDevices() {
        val item = OptimizationCatalog.byId("telephony_services")!!
        // Nothing turned off yet: setting at its stock value, apps enabled and installed.
        val values = item.tweaks.associate { it.key to when (it) { is SettingTweak -> "1"; is UninstallAppTweak -> "1"; else -> "0" } }
        assertEquals(ItemStatus.NOT_APPLIED, OptimizationRepository.statusOf(item, values, DeviceCaps(hasTelephony = false)))
        assertEquals(ItemStatus.UNAVAILABLE, OptimizationRepository.statusOf(item, values, DeviceCaps(hasTelephony = true)))
    }

    @Test fun phantomLimitUsesTheRightKnobPerAndroidVersion() {
        val item = OptimizationCatalog.byId("phantom_processes")!!
        val android12 = OptimizationRepository.statusScript(item.tweaks, 31).lines()
        val android14 = OptimizationRepository.statusScript(item.tweaks, 34).lines()
        // Index 0 = settings key (12L+), index 1 = device_config flag (Android 12 only).
        assertTrue(android12.any { it == "echo \"0|$ABSENT\"" })
        assertTrue(android12.any { it.startsWith("echo \"1|\$(device_config get activity_manager max_phantom_processes") })
        assertTrue(android14.any { it.startsWith("echo \"0|\$(settings get global settings_enable_monitor_phantom_procs") })
        assertTrue(android14.any { it == "echo \"1|$ABSENT\"" })
    }

    @Test fun exemptBucketDoesNotCountAgainstTheItem() {
        // KPA: GMS and Play Store are exempt (5), Gboard restricted, updater background-blocked.
        val values = gmsItem.tweaks.associate { t ->
            t.key to when {
                t is AppOpTweak -> "RUN_IN_BACKGROUND: ignore"
                t.pkg == "com.google.android.gms" || t.pkg == "com.android.vending" -> "5"
                else -> "45"
            }
        }
        assertEquals(ItemStatus.APPLIED, OptimizationRepository.statusOf(gmsItem, values))
    }

    @Test fun ineffectiveTweaksAreLeftOut() {
        // KPA: the AYANEO updater stays in bucket 20 whatever set-standby-bucket does.
        val values = gmsItem.tweaks.associate { t ->
            t.key to when {
                t is AppOpTweak -> "RUN_IN_BACKGROUND: ignore"
                t.pkg == "com.ayaneo.update" -> "20"
                else -> "45"
            }
        }
        assertEquals(ItemStatus.PARTIAL, OptimizationRepository.statusOf(gmsItem, values))
        assertEquals(
            ItemStatus.APPLIED,
            OptimizationRepository.statusOf(gmsItem, values, ineffective = setOf("bucket:com.ayaneo.update")),
        )
    }

    @Test fun anIneffectiveMarkNeverHidesTheItemAndGoesOnceTheTweakTook() {
        // A check that could not see the loop left this mark; the loop itself may be running or not.
        val item = OptimizationCatalog.byId("controller_sleep")!!
        val (setting, pin) = item.tweaks.map { it.key }
        val mark = setOf(setting)
        fun status(v: String) = OptimizationRepository.statusOf(item, mapOf(setting to v, pin to "na"), ineffective = mark)
        // Listed either way, so it can be turned off or on.
        assertEquals(ItemStatus.APPLIED, status("1"))
        assertEquals(ItemStatus.NOT_APPLIED, status("0"))
        assertEquals(setting, OptimizationRepository.applicableTweaks(item, mapOf(setting to "1", pin to "na"), mark).single().key)
        // What the model does not have stays out.
        assertEquals(ItemStatus.UNAVAILABLE, status("na"))
        // The mark goes when the tweak reads as applied, and only then.
        assertEquals(mark, OptimizationRepository.tookAfterAll(item.tweaks, mapOf(setting to "1", pin to "na"), mark))
        assertEquals(emptySet<String>(), OptimizationRepository.tookAfterAll(item.tweaks, mapOf(setting to "0", pin to "na"), mark))
        assertEquals(emptySet<String>(), OptimizationRepository.tookAfterAll(item.tweaks, mapOf(setting to "1", pin to "na"), emptySet()))
    }

    @Test fun freezerNeedsKernelSupport() {
        val freezer = OptimizationCatalog.byId("app_freezer")!!
        val values = mapOf(freezer.tweaks.single().key to "null")
        assertTrue(OptimizationRepository.parseFreezerSupport("I=x\nfreezer|1\n0|null"))
        assertFalse(OptimizationRepository.parseFreezerSupport("freezer|0\r\n"))
        assertEquals(ItemStatus.UNAVAILABLE, OptimizationRepository.statusOf(freezer, values, DeviceCaps(hasFreezer = false)))
        assertEquals(ItemStatus.NOT_APPLIED, OptimizationRepository.statusOf(freezer, values, DeviceCaps(hasFreezer = true)))
    }

    @Test fun propItemsNeedRoot() {
        val fifo = OptimizationCatalog.byId("fifo_ui")!!
        val values = mapOf(fifo.tweaks.single().key to "")
        assertEquals(ItemStatus.UNAVAILABLE, OptimizationRepository.statusOf(fifo, values, DeviceCaps(hasRoot = false)))
        assertEquals(ItemStatus.NOT_APPLIED, OptimizationRepository.statusOf(fifo, values, DeviceCaps(hasRoot = true)))
    }

    @Test fun neverTouchesCorePhonePackages() {
        val pkgs = OptimizationCatalog.items.flatMap { it.tweaks }.mapNotNull { it.pkg }.toSet()
        listOf("com.android.phone", "com.android.providers.telephony", "com.android.providers.contacts")
            .forEach { assertFalse("$it must not be disabled", it in pkgs) }
    }
}

class DeviceFixTest {
    private val navbar = OptimizationCatalog.byId("hide_navbar")!!

    @Test fun navbarFixIsADeviceFix() {
        assertTrue(navbar.deviceFix)
        assertFalse(OptimizationCatalog.items.filter { !it.deviceFix }.any { it.id == "hide_navbar" })
    }

    @Test fun overlayTweakCommands() {
        val t = OverlayTweak(
            "com.android.internal.systemui.navbar.gestural",
            "com.android.internal.systemui.navbar.threebutton",
        )
        assertTrue(t.applyCmd().contains("install-existing --user 0 com.android.internal.systemui.navbar.gestural"))
        assertTrue(t.applyCmd().endsWith("enable-exclusive --category com.android.internal.systemui.navbar.gestural"))
        assertTrue(t.isApplied("1"))
        assertFalse(t.isApplied("0"))
        assertTrue(t.undoCmd(null).endsWith("enable-exclusive --category com.android.internal.systemui.navbar.threebutton"))
    }
}

class ScreenGhostingFixTest {
    @Test fun refusedServiceCallFails() {
        // `service call` exits 0 even when SurfaceFlinger refuses: the command must turn that into
        // a failure so the app falls back to the guided Developer options step.
        val apply = com.brumeh.pocketnuts.optimize.DisableHwOverlaysTweak.applyCmd()
        assertTrue(apply.contains("service call SurfaceFlinger 1008 i32 1"))
        assertTrue(apply.contains("*Error*"))
        assertTrue(com.brumeh.pocketnuts.optimize.DisableHwOverlaysTweak.undoCmd(null).contains("i32 0"))
    }

    @Test fun ghostingFixIsGuidedAndVolatile() {
        val item = OptimizationCatalog.byId("screen_ghosting")!!
        assertTrue(item.deviceFix)
        assertTrue(item.volatile)
        assertTrue(item.manualSettingsAction != null && item.manualStepsOnRes != null && item.manualStepsOffRes != null)
    }

    @Test fun swapIntervalOnlyWhereAdrenoReadsItWithRoot() {
        val swap = com.brumeh.pocketnuts.optimize.EglSwapIntervalTweak
        val overlays = com.brumeh.pocketnuts.optimize.DisableHwOverlaysTweak
        val item = OptimizationCatalog.byId("screen_ghosting")!!
        // Overlays last: apply's exit status is the 1008 call's, so a refusal still means the manual step.
        assertEquals(listOf(swap, overlays), item.tweaks)
        assertEquals(
            "if [ \"\$(id -u)\" = 0 ] && grep -q vendor.debug.egl.swapinterval /vendor/lib64/egl/eglSubDriverAndroid.so 2>/dev/null; " +
                "then getprop vendor.debug.egl.swapinterval; else echo na; fi",
            swap.readCmd(),
        )
        assertEquals("setprop vendor.debug.egl.swapinterval '0'", swap.applyCmd())
        // Unset before: undo empties it again.
        assertEquals("setprop vendor.debug.egl.swapinterval ''", swap.undoCmd(""))
        fun status(swapValue: String, overlay: String) =
            OptimizationRepository.statusOf(item, mapOf(swap.key to swapValue, overlays.key to overlay))
        // Pocket Air Mini (Shizuku, Mali): the prop is out, the item is the overlay switch alone, as before.
        assertTrue(swap.isNotApplicable("na"))
        assertEquals(listOf(overlays), OptimizationRepository.applicableTweaks(item, mapOf(swap.key to "na", overlays.key to "0")))
        assertEquals(ItemStatus.NOT_APPLIED, status("na", "0"))
        assertEquals(ItemStatus.APPLIED, status("na", "1"))
        // Pocket S mini (xsu, Adreno): both.
        assertEquals(ItemStatus.NOT_APPLIED, status("", "0"))
        assertEquals(ItemStatus.PARTIAL, status("", "1"))
        assertEquals(ItemStatus.APPLIED, status("0", "1"))
    }

    @Test fun duraSpeedUndoTurnsItBackOn() {
        val t = OptimizationCatalog.byId("duraspeed_off")!!.tweaks.first() as SettingTweak
        assertEquals("com.mediatek.duraspeed", t.pkg)
        // No key on stock firmware, and deleting it leaves DuraSpeed off: undo must write 1.
        assertEquals("settings put global setting.duraspeed.enabled '1'", t.undoCmd(null))
        assertEquals("settings put global setting.duraspeed.enabled '0'", t.undoCmd("0"))
        assertEquals("settings delete global wifi_scan_always_enabled", SettingTweak("global", "wifi_scan_always_enabled", "0").undoCmd("null"))
    }

    @Test fun vsyncFixWritesALiteralShellLoop() {
        val apply = com.brumeh.pocketnuts.optimize.VsyncKickTweak.applyCmd()
        // Quoted heredoc: the loop's own variables reach the device unexpanded.
        assertTrue(apply.contains("<<'EOF'\necho \$\$ > /data/local/tmp/pocketnuts_vsync.pid\n"))
        assertTrue(apply.contains("idle=\$((idle+1))"))
        assertTrue(apply.contains("grep -qiE 'dolphin|sx2|vita3k|azahar|rpcsx'"))
        assertTrue(apply.endsWith("\nEOF\nnohup sh /data/local/tmp/pocketnuts_vsync.sh >/dev/null 2>&1 &"))
        // A restart first stops the running loop.
        assertTrue(apply.startsWith(com.brumeh.pocketnuts.optimize.VsyncKickTweak.undoCmd(null)))
    }

    @Test fun controllerSleepLoopIsLiteralAndUndoGivesTheControllerBack() {
        val t = com.brumeh.pocketnuts.optimize.ControllerSleepTweak
        val apply = inner(t.applyCmd())
        val undo = inner(t.undoCmd(null))
        assertTrue(apply.contains("<<'EOF'\necho \$\$ > /data/local/tmp/pocketnuts_ctrl.pid\n"))
        assertTrue(apply.contains("-s screen_toggled:I"))
        assertTrue(apply.contains("-ge 600 ]"))
        // Its own process group, so undo also stops logcat and the reader.
        assertTrue(apply.endsWith("\nEOF\nsetsid nohup sh /data/local/tmp/pocketnuts_ctrl.sh >/dev/null 2>&1 </dev/null &"))
        assertTrue(apply.startsWith(undo))
        // A heredoc with ytsu: the temporary folder has to be set inside the plain shell.
        assertTrue(undo.startsWith("TMPDIR=/data/local/tmp\n"))
        assertTrue(undo.contains("kill -- -\$p"))
        assertTrue(undo.endsWith("[ -e /data/local/tmp/pocketnuts_ctrl.dropped ] && settings put system yt_usb_switch_status 1; rm -f /data/local/tmp/pocketnuts_ctrl.dropped"))
        assertTrue(t.isNotApplicable("na"))
        assertTrue(t.isApplied("1"))
    }

    /** The commands inside `sh -c '...'`, unquoted. */
    private fun inner(cmd: String): String {
        assertTrue(cmd, cmd.startsWith("sh -c '") && cmd.endsWith("'"))
        return cmd.removePrefix("sh -c '").removeSuffix("'").replace("'\\''", "'")
    }

    @Test fun controllerSleepApplyWritesItsScriptThroughTheInnerShell() {
        assumeTrue("needs sh", runCatching { sh("echo 1") == "1" }.getOrDefault(false))
        val t = com.brumeh.pocketnuts.optimize.ControllerSleepTweak
        val dir = java.nio.file.Files.createTempDirectory("ctrl").toFile()
        val d = dir.path.replace('\\', '/')
        fun stub(name: String, body: String) = java.io.File(dir, "bin/$name").apply { parentFile!!.mkdirs(); writeText("#!/bin/sh\n$body\n"); setExecutable(true) }
        stub("settings", "echo \"\$@\" >> '$d/settings.log'")
        // Not started for real: only what it would start.
        stub("setsid", "echo \"\$@\" > '$d/started'")
        fun run(cmd: String) = sh("cd '$d'; PATH=\"\$PWD/bin:\$PATH\"; export PATH\n${cmd.replace("/data/local/tmp", d)}\necho rc=\$?\nwait; sleep 0.5")

        assertEquals("rc=0", run(t.applyCmd()))
        val script = java.io.File(dir, "pocketnuts_ctrl.sh").readText()
        // Byte for byte what the heredoc holds: no quote lost or added by the wrapping.
        assertEquals(inner(t.applyCmd()).substringAfter("<<'EOF'\n").substringBefore("\nEOF\n").replace("/data/local/tmp", d) + "\n", script)
        assertTrue("'mWakefulness=(Asleep|Dozing)'" in script)
        assertEquals("", sh("set -n\n$script"))
        assertEquals("nohup sh $d/pocketnuts_ctrl.sh", java.io.File(dir, "started").readText().trim())

        // Undo gives the controller back when the loop had turned it off, and leaves no file.
        java.io.File(dir, "pocketnuts_ctrl.dropped").writeText("")
        assertEquals("rc=0", run(t.undoCmd(null)))
        assertEquals("put system yt_usb_switch_status 1", java.io.File(dir, "settings.log").readText().trim())
        assertEquals(emptyList<String>(), dir.list()!!.filter { it.startsWith("pocketnuts") })
        dir.deleteRecursively()
        // The pin variant needs real root all along: not wrapped.
        assertFalse(ControllerPinTweak.applyCmd().startsWith("sh -c") || ControllerPinTweak.undoCmd(null).startsWith("sh -c"))
    }

    /** Runs [script] with sh; from a file, as on Windows the JVM breaks the quotes of a `sh -c` argument. */
    private fun sh(script: String, shell: String = "sh"): String {
        val f = java.io.File.createTempFile("nuts", ".sh").apply { writeText(script) }
        return ProcessBuilder(shell, f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim().also { f.delete() }
    }

    @Test fun aLoopIsFoundByItsOwnScriptInACommandLineWithNuls() {
        assumeTrue("needs sh", runCatching { sh("echo 1") == "1" }.getOrDefault(false))
        val dir = java.nio.file.Files.createTempDirectory("proc").toFile()
        val d = dir.path.replace('\\', '/')
        val ctrl = "/data/local/tmp/pocketnuts_ctrl.sh"
        val pin = "/data/local/tmp/pocketnuts_ctrl5v.sh"
        fun runs(script: String, vararg args: String): Boolean {
            java.io.File(dir, "42").mkdirs()
            java.io.File(dir, "42/cmdline").writeText(args.joinToString("") { it + "\u0000" })
            java.io.File(dir, "pid").writeText("42\n")
            return sh("if ${com.brumeh.pocketnuts.optimize.loopRuns(script, "$d/pid", d)}; then echo yes \$p; fi") == "yes 42"
        }
        assertTrue(runs(ctrl, "sh", ctrl))
        assertTrue(runs(pin, "sh", pin))
        // The two controller loops are not each other, and a reused pid is not ours.
        assertFalse(runs(ctrl, "sh", pin))
        assertFalse(runs(pin, "sh", ctrl))
        assertFalse(runs(ctrl, "com.android.systemui"))
        // No such process, or no pid file: quiet, not running.
        java.io.File(dir, "42").deleteRecursively()
        assertEquals("no", sh("if ${com.brumeh.pocketnuts.optimize.loopRuns(ctrl, "$d/pid", d)}; then echo yes; else echo no; fi"))
        java.io.File(dir, "pid").delete()
        assertEquals("no", sh("if ${com.brumeh.pocketnuts.optimize.loopRuns(ctrl, "$d/pid", d)}; then echo yes; else echo no; fi"))
        dir.deleteRecursively()
        // The PC's grep reads past NULs, toybox's does not: no tweak may give cmdline straight to grep.
        val cmds = OptimizationCatalog.items.flatMap { it.tweaks }.flatMap { listOf(it.readCmd(), it.applyCmd(), it.undoCmd(null)) }
        assertTrue(cmds.any { "cmdline" in it })
        assertEquals(emptyList<String>(), cmds.filter { Regex("grep[^|;&]*cmdline").containsMatchIn(it) })
        // Nor straight to toybox tr: a pid that exits mid-read left it spinning at full CPU. cat ends on the error.
        assertEquals(emptyList<String>(), cmds.filter { Regex("tr [^|;&]*<[^|;&]*cmdline").containsMatchIn(it) })
        assertTrue(com.brumeh.pocketnuts.optimize.loopRuns(ctrl, "/x.pid").endsWith("&& cat /proc/\$p/cmdline 2>/dev/null | tr '\\0' '\\n' | grep -qxF $ctrl"))
    }

    @Test fun controllerPinIsFoundOnlyWhenEveryPartAgrees() {
        assumeTrue("needs sh", runCatching { sh("echo 1") == "1" }.getOrDefault(false))
        // The Pocket S2 Pro's device tree, cut down: three pins on the charger, only one is the controller's.
        fun pin(change: java.io.File.() -> Unit): String {
            val root = java.nio.file.Files.createTempDirectory("dt").toFile()
            fun java.io.File.put(name: String, text: String) = resolve(name).apply { parentFile!!.mkdirs(); writeText(text, Charsets.ISO_8859_1) }
            fun h(vararg v: Int) = v.joinToString("") { "\u0000\u0000\u0005" + it.toChar() }
            root.put("soc/qcom,pmic_glink/qcom,battery_charger/pinctrl-names", "default\u0000sleep\u0000")
            root.put("soc/qcom,pmic_glink/qcom,battery_charger/pinctrl-0", h(0x92, 0x93, 0x94))
            root.put("soc/qcom,pmic_glink/qcom,battery_charger/pinctrl-1", h(0x95, 0x96, 0x97))
            val tlmm = "soc/pinctrl@f000000"
            fun state(name: String, phandle: Int, gpio: Int, level: String) {
                root.put("$tlmm/$name/phandle", h(phandle))
                root.put("$tlmm/$name/mux/pins", "gpio$gpio\u0000")
                root.put("$tlmm/$name/config/pins", "gpio$gpio\u0000")
                root.put("$tlmm/$name/config/$level", "")
            }
            root.put("$tlmm/phandle", h(0xc5))
            state("usb-typec-pwr5v0-gpio-default", 0x92, 108, "output-high")
            state("usb-typec-vbus-en5v-gpio-default", 0x93, 109, "output-high")
            state("usb-handle-en5v-gpio-default", 0x94, 28, "output-high")
            state("usb-typec-pwr5v0-gpio-sleep", 0x95, 108, "output-low")
            state("usb-typec-vbus-en5v-gpio-sleep", 0x96, 109, "output-low")
            state("usb-handle-en5v-gpio-sleep", 0x97, 28, "output-low")
            for ((base, ngpio, phandle) in listOf(Triple(289, 12, 0xc4), Triple(301, 211, 0xc5))) {
                root.put("gpio/gpiochip$base/base", "$base\n")
                root.put("gpio/gpiochip$base/ngpio", "$ngpio\n")
                root.put("gpio/gpiochip$base/device/of_node/phandle", h(phandle))
            }
            root.change()
            val p = root.path.replace('\\', '/')
            return sh(ControllerPinTweak.resolve(p, "$p/gpio") + "\npin").also { root.deleteRecursively() }
        }
        val tlmm = "soc/pinctrl@f000000"
        val on = "$tlmm/usb-handle-en5v-gpio-default"
        val off = "$tlmm/usb-handle-en5v-gpio-sleep"
        assertEquals("329", pin { })
        // Another chip base, as another kernel may give: the number follows.
        assertEquals("540", pin { resolve("gpio/gpiochip301").renameTo(resolve("gpio/gpiochip512")); resolve("gpio/gpiochip512/base").writeText("512\n") })
        // Missing parts.
        assertEquals("", pin { resolve("soc/qcom,pmic_glink").deleteRecursively() })
        assertEquals("", pin { resolve(on).deleteRecursively() })
        assertEquals("", pin { resolve(off).deleteRecursively() })
        assertEquals("", pin { resolve("gpio/gpiochip301").deleteRecursively() })
        // Ambiguous: two chargers, two chips for the same node, two nodes in one state, two pins in a node.
        assertEquals("", pin { resolve("soc/qcom,pmic_glink").copyRecursively(resolve("soc/other")) })
        assertEquals("", pin { resolve("gpio/gpiochip301").copyRecursively(resolve("gpio/gpiochip900")); resolve("gpio/gpiochip900/base").writeText("900\n") })
        assertEquals("", pin { resolve(on).copyRecursively(resolve("$tlmm/usb-handle-en5v-2")) })
        assertEquals("", pin { for (d in listOf(on, off)) resolve("$d/config/pins").writeText("gpio28\u0000gpio29\u0000") })
        // Base or size that does not match the chip, states that disagree, a node the charger does not use.
        assertEquals("", pin { resolve("gpio/gpiochip301/base").writeText("289\n") })
        assertEquals("", pin { resolve("gpio/gpiochip301/base").delete() })
        assertEquals("", pin { resolve("gpio/gpiochip301/ngpio").writeText("28\n") })
        assertEquals("", pin { resolve("$off/config/pins").writeText("gpio29\u0000") })
        assertEquals("", pin { resolve("$on/config/output-high").renameTo(resolve("$on/config/output-low")) })
        assertEquals("", pin { resolve("$on/phandle").writeText("\u0000\u0000\u0005\u0011") })
        assertEquals("", pin { resolve("soc/qcom,pmic_glink/qcom,battery_charger/pinctrl-names").writeText("sleep\u0000default\u0000") })
    }

    @Test fun controllerPinLoopWritesOnlyWhatTheDriverLoweredAndGivesItBack() {
        val t = ControllerPinTweak
        val apply = t.applyCmd()
        assertTrue(apply.startsWith(t.undoCmd(null)))
        // Checked before the loop starts; a refusal is a failed apply, not a fix that is on.
        assertTrue(apply.endsWith("\nEOF\nif sh /data/local/tmp/pocketnuts_ctrl5v.sh check; then setsid nohup sh /data/local/tmp/pocketnuts_ctrl5v.sh >/dev/null 2>&1 </dev/null & else rm -f /data/local/tmp/pocketnuts_ctrl5v.sh /data/local/tmp/pocketnuts_ctrl5v.pid; false; fi"))
        assertTrue("-ge 600 ]" in apply)
        // No pin number anywhere, and never the direction.
        assertFalse(Regex("gpio\\d").containsMatchIn(apply + t.readCmd()))
        assertFalse("> /sys/class/gpio/gpio\$N/direction" in apply)
        assertTrue(t.undoCmd(null).endsWith("rm -f /data/local/tmp/pocketnuts_ctrl5v.held"))
        // Same item as the Pocket Micro's: each model uses the one that exists there.
        val item = OptimizationCatalog.byId("controller_sleep")!!
        val (setting, pin) = item.tweaks.map { it.key }
        fun status(s: String, p: String) = OptimizationRepository.statusOf(item, mapOf(setting to s, pin to p))
        assertEquals(ItemStatus.NOT_APPLIED, status("na", "0"))
        assertEquals(ItemStatus.APPLIED, status("na", "1"))
        assertEquals(ItemStatus.APPLIED, status("1", "na"))
        assertEquals(ItemStatus.UNAVAILABLE, status("na", "na"))

        assumeTrue("needs sh", runCatching { sh("echo 1") == "1" }.getOrDefault(false))
        for (cmd in listOf(apply, t.readCmd(), com.brumeh.pocketnuts.optimize.ControllerSleepTweak.applyCmd(), inner(com.brumeh.pocketnuts.optimize.ControllerSleepTweak.applyCmd()), com.brumeh.pocketnuts.optimize.ControllerSleepTweak.readCmd())) {
            assertEquals("", sh("set -n\n$cmd"))
            // The script inside the heredoc too.
            if ("<<'EOF'\n" in cmd) assertEquals("", sh("set -n\n" + cmd.substringAfter("<<'EOF'\n").substringBefore("\nEOF\n")))
        }
        // Nothing of ours held: putting things back touches nothing, whatever the pin reads.
        assertEquals("", sh(t.undoCmd(null).substringAfter("ctrl5v.pid; ")))
    }

    @Test fun controllerPinIsRaisedAsSoonAsTheDriverLowersItAfterASleepRequest() {
        val apply = ControllerPinTweak.applyCmd()
        assertTrue("-s screen_toggled:I power_sleep_requested:I " in apply)
        assertTrue("*power_sleep_requested*) requested ;;" in apply)
        // The Pocket Micro's loop has no use for it.
        assertFalse("power_sleep_requested" in com.brumeh.pocketnuts.optimize.ControllerSleepTweak.applyCmd())

        // The loop's clock is EPOCHREALTIME (mksh on the device); dash, the CI's sh, has none.
        val shell = listOf("sh", "bash").firstOrNull { runCatching { sh("echo \${EPOCHREALTIME:+y}", it) == "y" }.getOrDefault(false) }
        assumeTrue("needs a shell with EPOCHREALTIME", shell != null)
        val dir = java.nio.file.Files.createTempDirectory("pin").toFile()
        val d = dir.path.replace('\\', '/')
        val script = apply.substringAfter("<<'EOF'\n").substringBefore("\nEOF\n")
        fun fn(name: String) = "$name() {" + script.substringAfter("\n$name() {").substringBefore("\n}\n") + "\n}"
        val reads = script.lines().first { it.trim().startsWith("reads()") }
        // take/give and dumpsys stand in for sysfs and the power service; the pin is a plain file.
        fun run(steps: String, awake: Boolean = false): List<String> {
            java.io.File(dir, "log").delete()
            java.io.File(dir, "pin").writeText("1\n")
            sh(
                """
                V=$d/pin
                take() { echo take >> $d/log; }
                give() { echo give >> $d/log; }
                dumpsys() { echo mWakefulness=${if (awake) "Awake" else "Asleep"}; }
                $reads
                ${fn("requested").replace("/data/local/tmp/pocketnuts_ctrl5v.held", "$d/held")}
                ${fn("slept")}
                ok=1; kept=0; soon=0; raised=0
                $steps
                echo "pin=${'$'}(cat $d/pin) raised=${'$'}raised soon=${'$'}soon kept=${'$'}kept" >> $d/log
                """.trimIndent(),
                shell!!,
            )
            return java.io.File(dir, "log").readLines()
        }
        // The driver lowers it 0.3 s after the request: raised again, and slept does not take it twice.
        assertEquals(listOf("take", "pin=1 raised=1 soon=0 kept=1"), run("( sleep 0.3; echo 0 > $d/pin ) &\nrequested\nslept"))
        // Sleep called off before the panel went off: the pin is never lowered, so it is handed back.
        assertEquals(listOf("take", "give", "pin=1 raised=0 soon=0 kept=0"), run("requested", awake = true))
        // Already kept from this sleep, or the pin failed its check: nothing taken.
        assertEquals(listOf("pin=1 raised=0 soon=0 kept=1"), run("kept=1\nrequested"))
        assertEquals(listOf("pin=1 raised=0 soon=0 kept=0"), run("ok=0\nrequested"))
        // No sleep request seen (fallback): slept takes the pin itself and waits for the driver's low.
        assertEquals(listOf("take", "pin=0 raised=0 soon=0 kept=1"), run("echo 0 > $d/pin\nslept"))
        dir.deleteRecursively()
    }

    @Test fun saturationKeepsTheDotInAnyLocale() {
        val before = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale("pt", "BR"))
        try {
            assertEquals("service call SurfaceFlinger 1022 f 1.2", OptimizationRepository.saturationCmd(1.2f))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test fun surfaceFlingerRefusalIsNotSuccess() {
        fun ok(out: String, code: Int = 0) = OptimizationRepository.surfaceFlingerOk(com.brumeh.pocketnuts.shell.ShellResult(code, out))
        assertTrue(ok("Result: Parcel(NULL)\n"))
        assertFalse(ok("Result: Parcel(Error: 0xffffffffffffffff \"Operation not permitted\")"))
        assertFalse(ok(""))
        assertFalse(ok("Result: Parcel(NULL)", code = 1))
    }

    @Test fun nightLightsTintComposesWithOurMatrix() {
        // ColorDisplayService's fit at the default 2850 K; the Block measured G 0.749, B 0.510.
        val w = DisplayState.tint(2850)
        assertEquals(1f, w[0], 1e-6f)
        assertEquals(0.749f, w[1], 0.002f)
        assertEquals(0.509f, w[2], 0.002f)
        fun matrix(warm: FloatArray?) = OptimizationRepository.colorMatrixCmd(0.05f, 1.04f, warm).substringAfter("i32 1 ").split(" ")
            .filter { it != "f" }.map { it.toFloat() }
        val plain = matrix(null)
        val warm = matrix(w)
        // Each channel's scale and offset times its tint; nothing else changes.
        for ((i, ch) in listOf(0 to 0, 5 to 1, 10 to 2, 12 to 0, 13 to 1, 14 to 2)) assertEquals(plain[i] * w[ch], warm[i], 1e-6f)
        assertEquals(1f, warm[15])
        // Our matrix at stock with Night Light on still writes the tint, not the identity.
        assertTrue(OptimizationRepository.colorMatrixCmd(0f, 1f, w).contains("i32 1 "))
    }

    @Test fun intensityFollowsAndroidsNightLightSlider() {
        // 0 % is Android's warmest-but-one end (4082 K), 100 % its warmest (2596 K); its default reads 83 %.
        assertEquals(4082, DisplayState.kelvinFor(0))
        assertEquals(2596, DisplayState.kelvinFor(100))
        assertEquals(DisplayState.DEFAULT_PERCENT, DisplayState.percentFor(DisplayState.DEFAULT_K))
        assertEquals(DisplayState.DEFAULT_K.toFloat(), DisplayState.kelvinFor(DisplayState.DEFAULT_PERCENT).toFloat(), 8f)
        assertEquals(3339, DisplayState.kelvinFor(50))
        // Every step survives the trip through Android's setting, and the ends clamp.
        for (p in 0..100) assertEquals(p, DisplayState.percentFor(DisplayState.kelvinFor(p)))
        assertEquals(0, DisplayState.percentFor(6500))
        assertEquals(100, DisplayState.percentFor(1000))
        assertEquals(2596, DisplayState.kelvinFor(150))
    }

    @Test fun ownWarmToneIsTheTintAfterBlackLevelAndContrast() {
        val w = DisplayState.tint(DisplayState.kelvinFor(DisplayState.DEFAULT_PERCENT))
        fun matrix(c: Float, g: Float) = OptimizationRepository.colorMatrixCmd(c, g, w).substringAfter("i32 1 ").split(" ")
            .filter { it != "f" }.map { it.toFloat() }
        // At stock black level and contrast: only the tint on the diagonal, no offsets.
        val stock = matrix(0f, 1f)
        assertEquals(listOf(w[0], w[1], w[2], 1f), listOf(stock[0], stock[5], stock[10], stock[15]))
        assertEquals(listOf(0f, 0f, 0f), listOf(stock[12], stock[13], stock[14]))
        // With them: a black pixel still maps to black and white to the tint colour, per channel.
        val m = matrix(0.05f, 1.04f)
        for ((ch, i) in listOf(0 to 0, 1 to 5, 2 to 10)) {
            val offset = m[12 + ch]
            assertTrue(offset <= 0f)
            val plainWhite = OptimizationRepository.colorMatrixCmd(0.05f, 1.04f).substringAfter("i32 1 ").split(" ")
                .filter { it != "f" }.map { it.toFloat() }.let { it[i] + it[12 + ch] }
            assertEquals(plainWhite * w[ch], m[i] + offset, 1e-6f)
        }
    }

    @Test fun aFileWithoutWarmToneLeavesItAlone() {
        assertNull(OptimizationRepository.warmFromFile(null, null))
        assertNull(OptimizationRepository.warmFromFile(null, 50))
        assertEquals(false to 40, OptimizationRepository.warmFromFile(false, 40))
        assertEquals(true to DisplayState.DEFAULT_PERCENT, OptimizationRepository.warmFromFile(true, null))
        assertEquals(true to 100, OptimizationRepository.warmFromFile(true, 140))
    }

    @Test fun readsTheIntAServiceCallReturned() {
        assertEquals(3339, OptimizationRepository.parcelInt("Result: Parcel(00000000 00000d0b   '........')"))
        assertEquals(1, OptimizationRepository.parcelInt("Result: Parcel(00000000 00000001   '........')"))
        // A refused call replies with an exception header and a message, not a value.
        assertNull(OptimizationRepository.parcelInt("Result: Parcel(\n  0x00000000: ffffffff 00000080 00650050 006d0072 '........P.e.r.m.'"))
        assertNull(OptimizationRepository.parcelInt(""))
    }

    @Test fun readsNightLightScheduleAndColorOverrides() {
        val d = DisplayState.parse("1\n3000\n0\n1\n75600000\n21600000\n0\n1")
        assertEquals(1, d.autoMode)
        assertEquals(21 * 3_600_000, d.startMs)
        assertEquals(6 * 3_600_000, d.endMs)
        assertTrue(d.colorOverride)
        // Unset: no schedule, Android's default times, nothing overriding.
        val unset = DisplayState.parse("null\nnull\nnull\nnull\nnull\nnull\nnull\nnull")
        assertEquals(DisplayState(nightLight = false, kelvin = DisplayState.DEFAULT_K, extraDim = false), unset)
        assertEquals(22 * 3_600_000, unset.startMs)
        assertEquals(DisplayState.KEYS.size, DisplayState.COMMAND.split(";").size - 1)
    }

    @Test fun readsNightLightAndExtraDimFromSettings() {
        assertEquals(DisplayState(nightLight = true, kelvin = 3400, extraDim = false), DisplayState.parse("1\n3400\n0"))
        // Unset settings read "null": off, default temperature.
        assertEquals(DisplayState(nightLight = false, kelvin = DisplayState.DEFAULT_K, extraDim = false), DisplayState.parse("null\nnull\nnull"))
        assertTrue(DisplayState.parse("0\nnull\n1").extraDim)
        assertNull(DisplayState.parse("0\n2850\n0").warm)
        // Out of the system's range: clamped like the system does.
        assertEquals(DisplayState.tint(2596)[2], DisplayState.tint(1000)[2], 1e-6f)
    }

    @Test fun blackLevelKeepsWhiteAndResetsToIdentity() {
        assertEquals("service call SurfaceFlinger 1015 i32 0", OptimizationRepository.colorMatrixCmd(0f))
        val f = OptimizationRepository.colorMatrixCmd(0.05f).substringAfter("i32 1 ").split(" ")
            .filter { it != "f" }.map { it.toFloat() }
        assertEquals(16, f.size)
        // Column-major: scale on the diagonal, the offset in the last column.
        assertEquals(1f, f[0] + f[12], 1e-6f)
        assertEquals(0f, 0.05f * f[0] + f[12], 1e-6f)
        assertEquals(1, listOf(f[0], f[5], f[10]).distinct().size)
        assertEquals(1f, f[15])
    }

    @Test fun contrastPivotsOnMidGreyAndStacksWithBlackLevel() {
        fun matrix(c: Float, g: Float) = OptimizationRepository.colorMatrixCmd(c, g).substringAfter("i32 1 ").split(" ")
            .filter { it != "f" }.map { it.toFloat() }
        assertEquals("service call SurfaceFlinger 1015 i32 0", OptimizationRepository.colorMatrixCmd(0f, 1f))
        // Contrast alone keeps mid-grey (sRGB 0.5, linear 0.214: the matrix works in linear light) in place.
        val p = OptimizationRepository.MID_GREY
        val m = matrix(0f, 1.2f)
        assertEquals(p, p * m[0] + m[12], 1e-6f)
        assertEquals(1.2f, m[0], 1e-6f)
        // Both: black level first (c maps to 0), then contrast around mid-grey.
        val b = matrix(0.05f, 1.2f)
        val x = 0.3f
        val expected = ((x - 0.05f) / 0.95f - p) * 1.2f + p
        assertEquals(expected, x * b[0] + b[12], 1e-5f)
        assertEquals(1, listOf(b[0], b[5], b[10]).distinct().size)
    }

    @Test fun chargerWakeIsLeftOutOfApplyAll() {
        val item = OptimizationCatalog.byId("no_charger_wake")!!
        assertFalse(item.inApplyAll)
        assertEquals(listOf("settings put global theater_mode_on '1'"), item.tweaks.map { it.applyCmd() })
        // The controller kept in sleep costs battery, so it stays out too.
        assertEquals(
            listOf("no_charger_wake", "controller_sleep"),
            OptimizationCatalog.items.filter { !it.inApplyAll }.map { it.id },
        )
    }

    @Test fun theaterModeIsTurnedOnAgainOnlyWhileWantedAndOff() {
        val wanted = setOf("no_charger_wake", "telemetry")
        // The power button woke the device and Android turned it off.
        assertTrue(OptimizationRepository.needsRearm(wanted, on = false))
        // Our own write wakes the job once more: nothing to do, so it does not loop.
        assertFalse(OptimizationRepository.needsRearm(wanted, on = true))
        // Undone, or never turned on: Android's own value is left alone.
        assertFalse(OptimizationRepository.needsRearm(setOf("telemetry"), on = false))
        // The watched setting is the one the item writes.
        assertEquals(listOf("settings put global ${OptimizationRepository.THEATER_MODE} '1'"), OptimizationCatalog.byId("no_charger_wake")!!.tweaks.map { it.applyCmd() })
    }

    @Test fun matrixComesBackOnStartAfterTheProcessWasKilled() {
        // Written in boot 7, app killed and started again in boot 7: back, whatever the reboot setting.
        assertTrue(OptimizationRepository.restoreOnStart(owns = true, reapplyAtBoot = false, writtenInBoot = 7, boot = 7))
        // A new boot follows the "re-apply after reboot" choice.
        assertTrue(OptimizationRepository.restoreOnStart(owns = true, reapplyAtBoot = true, writtenInBoot = 7, boot = 8))
        assertFalse(OptimizationRepository.restoreOnStart(owns = true, reapplyAtBoot = false, writtenInBoot = 7, boot = 8))
        // Stock: nothing to put back.
        assertFalse(OptimizationRepository.restoreOnStart(owns = false, reapplyAtBoot = true, writtenInBoot = 8, boot = 8))
    }

    @Test fun inversionAndCorrectionWakeTheMatrixJobAndKeepTheirMatrixWhileOn() {
        // Turning either off rewrites the whole matrix: the job must wake to put ours back.
        listOf("accessibility_display_inversion_enabled", "accessibility_display_daltonizer_enabled", "night_display_activated", "reduce_bright_colors_activated")
            .forEach { assertTrue(it, it in DisplayState.MATRIX_KEYS) }
        fun state(dim: String, inv: String, dal: String) = DisplayState.parse("0\n2850\n$dim\n0\n0\n0\n$inv\n$dal\n")
        assertFalse(state("0", "0", "0").keepsSystemMatrix)
        // While on, writing ours would undo the inversion or correction.
        assertTrue(state("0", "1", "0").keepsSystemMatrix)
        assertTrue(state("0", "0", "1").keepsSystemMatrix)
        assertTrue(state("1", "0", "0").keepsSystemMatrix)
        // Off again ("null" on a unit that never had it): ours goes back.
        assertFalse(state("0", "null", "null").keepsSystemMatrix)
    }

}
