package com.brumeh.ayaperf.debloat

import androidx.annotation.StringRes
import com.brumeh.ayaperf.R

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
        // app's networks when it is uninstalled: the KPA lost its Wi-Fi after the debloat
        // (28/11/2026). It does not run after setup, so keeping it costs nothing.
        "com.google.android.setupwizard",
    )

    /**
     * Package names end up inside shell commands, and presets can be imported from files, so
     * anything that is not a plain package name is rejected.
     */
    fun isValidPackageName(name: String): Boolean = PACKAGE_NAME.matches(name)

    fun isProtected(pkg: String, ownPackage: String): Boolean = pkg == ownPackage || pkg in PROTECTED
}
