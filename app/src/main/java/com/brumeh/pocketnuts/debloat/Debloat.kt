package com.brumeh.pocketnuts.debloat

import androidx.annotation.StringRes
import com.brumeh.pocketnuts.R

enum class PkgState(@StringRes val labelRes: Int) {
    INSTALLED(R.string.state_installed),
    DISABLED(R.string.state_disabled),

    /** Still on the system partition but uninstalled for user 0: can be restored. */
    REMOVED(R.string.state_removed),

    /** This firmware does not ship the package at all. */
    ABSENT(R.string.state_absent),
    ;

    val canRemove: Boolean get() = this == INSTALLED || this == DISABLED
    val canRestore: Boolean get() = this == REMOVED
}

enum class PkgGroup(@StringRes val labelRes: Int) {
    GOOGLE(R.string.group_google),
    QUALCOMM(R.string.group_qualcomm),
    AYANEO(R.string.group_ayaneo),
    ANDROID(R.string.group_android),
    OTHER(R.string.group_other),
    ;

    companion object {
        fun of(pkg: String): PkgGroup = when {
            pkg.startsWith("com.google.") || pkg == "com.android.vending" || pkg == "com.android.chrome" -> GOOGLE
            listOf("com.qualcomm.", "com.qti.", "vendor.qti.", "org.codeaurora.", "com.quicinc.")
                .any { pkg.startsWith(it) } -> QUALCOMM
            pkg.startsWith("com.ayaneo.") || pkg.startsWith("com.aya.") -> AYANEO
            pkg.startsWith("com.android.") || pkg.startsWith("android.") -> ANDROID
            else -> OTHER
        }
    }
}

data class DebloatEntry(
    val packageName: String,
    val label: String?,
    val group: PkgGroup,
    val state: PkgState,
    /** Never touched, even if a preset lists it (would break the system or this app). */
    val protected: Boolean,
    /** Side effect of removing it, shown under the name (captive portal login, contacts…). */
    @StringRes val cautionRes: Int? = null,
) {
    val actionable: Boolean get() = !protected && (state.canRemove || state.canRestore)
}

data class OpResult(val packageName: String, val success: Boolean, val message: String)

object DebloatRules {
    private val PACKAGE_NAME = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")

    /** Packages that must never be removed, whatever a preset says. */
    val PROTECTED = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.shell",
        "com.android.phone",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.providers.settings",
        "com.ayaneo.settings",
        "com.ayaneo.home",
        "moe.shizuku.privileged.api",
        // Active overlay of gesture navigation (KPA). Restoring it brings it back disabled, so
        // gestures break until `cmd overlay enable`; the Micro 2 nav bar fix also relies on it.
        "com.android.internal.systemui.navbar.gestural",
        // Wi-Fi networks added during onboarding belong to the setup wizard, and Android deletes an
        // app's networks when it is uninstalled (the KPA lost its Wi-Fi). It does not run after
        // setup, so keeping it costs nothing.
        "com.google.android.setupwizard",
    )

    /**
     * Package names end up inside shell commands, and presets can be imported from files, so
     * anything that is not a plain package name is rejected.
     */
    fun isValidPackageName(name: String): Boolean = PACKAGE_NAME.matches(name)

    fun isProtected(pkg: String, ownPackage: String): Boolean = pkg == ownPackage || pkg in PROTECTED

    /**
     * Packages the app no longer removes but still restores, for those who removed them before. When the system
     * reports a change to a package removed for the user, AYANEO's home (1.0.43 and 1.0.50, Pocket DMG) asks for its
     * info, finds it gone and crashes. The first two get that change from their overlay, Wellbeing from AYANEO's
     * gamewindow service, which disables it at boot. Disabling one (optimizations) keeps the info, so that stays.
     */
    val KEPT = setOf(
        "com.android.carrierconfig",
        "com.android.cellbroadcastreceiver",
        "com.google.android.apps.wellbeing",
    )

    fun isKept(pkg: String): Boolean = pkg in KEPT

    /** Shown locked: protected, or kept and not removed (a removed kept package can only be restored). */
    fun locked(pkg: String, ownPackage: String, state: PkgState): Boolean =
        isProtected(pkg, ownPackage) || (isKept(pkg) && !state.canRestore)

    /**
     * Packages the presets remove that have a visible side effect. They stay removable (it is the
     * user's call) but the list explains what stops working.
     */
    private val CAUTIONS: Map<String, Int> = mapOf(
        "com.android.captiveportallogin" to R.string.caution_captive,
        "com.android.providers.contacts" to R.string.caution_contacts,
        "com.android.providers.calendar" to R.string.caution_calendar,
        "com.android.vpndialogs" to R.string.caution_vpn,
        "com.android.pacprocessor" to R.string.caution_proxy,
        "com.android.proxyhandler" to R.string.caution_proxy,
        "com.android.wallpaperpicker" to R.string.caution_wallpaper,
        "com.android.wallpapercropper" to R.string.caution_wallpaper,
        "com.android.wallpaper.livepicker" to R.string.caution_wallpaper,
        "com.android.soundpicker" to R.string.caution_sounds,
        "com.android.chrome" to R.string.caution_browser,
        "com.google.android.tts" to R.string.caution_tts,
        "com.google.android.syncadapters.contacts" to R.string.caution_google_sync,
        "com.google.android.syncadapters.calendar" to R.string.caution_google_sync,
        "com.android.internal.systemui.navbar.threebutton" to R.string.caution_navbar,
        "com.android.printspooler" to R.string.caution_printing,
        "com.android.bips" to R.string.caution_printing,
        "com.google.android.printservice.recommendation" to R.string.caution_printing,
        "com.android.backupconfirm" to R.string.caution_backup,
        "com.android.bluetoothmidiservice" to R.string.caution_midi,
        "com.android.managedprovisioning" to R.string.caution_workprofile,
        "com.android.hotspot2.osulogin" to R.string.caution_passpoint,
    )

    @StringRes
    fun caution(pkg: String): Int? = CAUTIONS[pkg]
}
