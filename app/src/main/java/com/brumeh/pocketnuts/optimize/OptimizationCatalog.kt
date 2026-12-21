package com.brumeh.pocketnuts.optimize

import androidx.annotation.StringRes
import com.brumeh.pocketnuts.R

enum class OptSection(@StringRes val labelRes: Int) {
    BACKGROUND(R.string.opt_section_background),
    TELEPHONY(R.string.opt_section_telephony),
    SYSTEM(R.string.opt_section_system),
    PERFORMANCE(R.string.opt_section_performance),
    DEVICE_FIX(R.string.tool_fixes),
}

/** When an item makes sense at all. */
enum class Requirement {
    NONE,

    /** Wi-Fi-only handhelds: no `android.hardware.telephony` feature (no modem). */
    NO_TELEPHONY,

    /**
     * Needs a root backend: `setprop sys.*` / `pm.dexopt.*` is denied to uid shell when SELinux
     * is enforcing (Konkr Pocket Advance with Shizuku).
     */
    ROOT,

    /** cgroup v2 freezer in the kernel (`cgroup.freeze`); missing on 4.14 kernels (KPA). */
    CGROUP_FREEZER,
}

data class OptimizationItem(
    val id: String,
    val section: OptSection,
    @StringRes val titleRes: Int,
    @StringRes val descRes: Int,
    val tweaks: List<Tweak>,
    /** How it works, behind the row's info button; [descRes] only says what the user gets. */
    @StringRes val moreRes: Int? = null,
    /** Lost on reboot (runtime props, buckets the system re-evaluates…): re-applied at boot. */
    val volatile: Boolean = false,
    /** Only takes effect after a reboot. */
    val needsReboot: Boolean = false,
    val requirement: Requirement = Requirement.NONE,
    /** Extra for gaming handhelds (the "Extra" badge). */
    val extra: Boolean = false,
    /** Left out of "Apply all": a side effect the user turns on knowingly. */
    val inApplyAll: Boolean = true,
    /** Shown in "Device fixes", only on models whose profile lists its id. */
    val deviceFix: Boolean = false,
    /**
     * When the app cannot change it itself, the user does it in this settings screen following
     * [manualStepsOnRes] / [manualStepsOffRes].
     */
    val manualSettingsAction: String? = null,
    @StringRes val manualStepsOnRes: Int? = null,
    @StringRes val manualStepsOffRes: Int? = null,
)

/**
 * The optimizations, one per toggle. Choices measured on Pocket DMG and Pocket Vert (Android 13/14):
 * - `settings put global sensor_privacy 1` is dropped: it is not what Android reads (dumpsys
 *   sensor_privacy stays "disabled"), so it did nothing.
 * - The freezer uses `settings global cached_apps_freezer` (the developer option, persistent)
 *   instead of `device_config`, which was back to null on both devices.
 * - Install-time compilation uses the `pm.dexopt.*` props that ART reads on Android 13+;
 *   `dalvik.vm.dex2oat-filter` is ignored there.
 * - Standby buckets drift back (GMS was at 10/30 instead of 45), so that item is volatile.
 */
object OptimizationCatalog {
    private const val GMS = "com.google.android.gms"

    private val backgroundRestricted = listOf(
        GMS,
        "com.android.vending",
        "com.google.android.inputmethod.latin",
        "com.ayaneo.update",
    )

    /**
     * Only the ops that stick. Location, contacts, Wi-Fi/Bluetooth scan and activity recognition
     * are backed by permissions GMS holds as SYSTEM_FIXED and go back to allow (DMG, Vert, KPA).
     */
    private val gmsBlockedOps = listOf(
        "SYSTEM_ALERT_WINDOW", "WAKE_LOCK", "GET_USAGE_STATS", "READ_DEVICE_IDENTIFIERS",
    )

    private val disabledApps = listOf(
        "com.google.android.feedback",
        "com.google.android.apps.turbo",
        "com.google.android.apps.wellbeing",
        "com.google.android.googlequicksearchbox",
        "com.google.android.apps.photos",
        "com.android.printspooler",
        "com.android.bips",
        "com.android.dreams.phototable",
        "com.android.managedprovisioning",
        "com.android.stk",
    )

    /**
     * Qualcomm's DDR power saver (PasrManager) on kalama (Pocket ACE, Pocket S): it takes memory blocks
     * offline in sleep and does not bring them back, so less RAM stays free until a reboot (3 of 16 GB on a Pocket S).
     */
    const val PASR = "com.qti.pasrservice"

    /**
     * Vendor apps marked persistent: Android starts them at boot even when disabled, so they are
     * uninstalled for the user instead (see [UninstallAppTweak]).
     */
    val persistentApps = setOf(
        PASR,
        "com.qualcomm.qti.uceShimService",
        "vendor.qti.imsrcs",
        "com.qti.dpmserviceapp",
        "com.qualcomm.qti.cne",
    )

    /** Disables [pkg], or uninstalls it for the user when it is a persistent vendor app. */
    private fun turnOff(pkg: String): Tweak = if (pkg in persistentApps) UninstallAppTweak(pkg) else DisableAppTweak(pkg)

    /**
     * Phone, SMS, IMS and SIM apps that do nothing on a handheld without a modem. Only the ones
     * installed on the device are touched. `com.android.phone` and the telephony/contacts providers
     * are left alone: other parts of Android query them.
     * On DMG and Vert, uceShimService alone was a ~84 MB persistent process (".dataservices").
     */
    private val telephonyApps = listOf(
        "com.qualcomm.qti.uceShimService",
        "vendor.qti.imsrcs",
        "org.codeaurora.ims",
        "com.qualcomm.qti.ims",
        "com.google.android.cellbroadcastreceiver",
        "com.google.android.cellbroadcastservice",
        "com.android.cellbroadcastreceiver",
        "com.android.cellbroadcastreceiver.module",
        "com.android.cellbroadcastservice",
        "com.android.simappdialog",
        // com.android.stk is already in disabledApps (a tweak must belong to one item only).
        "com.android.mms.service",
        "com.android.carrierconfig",
        "com.android.carrierdefaultapp",
        "com.android.ons",
        "com.android.emergency",
        "com.android.calllogbackup",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.messaging",
        "com.google.android.apps.messaging",
        "com.qualcomm.qti.simcontacts",
        "com.qualcomm.qti.uimGbaApp",
        "com.qualcomm.qti.uim",
        "com.qualcomm.qti.qcrilmsgtunnel",
        "com.qualcomm.qcrilmsgtunnel",
        "com.qti.qualcomm.datastatusnotification",
        "com.qualcomm.qti.remoteSimlockAuth",
        "com.qti.dpmserviceapp",
        "com.qualcomm.qti.dynamicddsservice",
        "com.qualcomm.qti.telephonyservice",
        "com.qualcomm.qti.callfeaturessetting",
        "com.qti.phone",
        "com.mediatek.gbaservice",
    )

    private val baseItems: List<OptimizationItem> = listOf(
        OptimizationItem(
            id = "restrict_google_background",
            section = OptSection.BACKGROUND,
            titleRes = R.string.opt_restrict_google_title,
            descRes = R.string.opt_restrict_google_desc,
            moreRes = R.string.opt_restrict_google_more,
            tweaks = backgroundRestricted.flatMap {
                listOf(AppOpTweak(it, "RUN_IN_BACKGROUND", "ignore"), StandbyBucketTweak(it))
            },
            volatile = true,
        ),
        OptimizationItem(
            id = "gms_permissions",
            section = OptSection.BACKGROUND,
            titleRes = R.string.opt_gms_permissions_title,
            descRes = R.string.opt_gms_permissions_desc,
            moreRes = R.string.opt_gms_permissions_more,
            tweaks = gmsBlockedOps.map { AppOpTweak(GMS, it, "ignore") },
            // Android re-syncs permission-backed app ops (FINE_LOCATION was back to allow).
            volatile = true,
        ),
        OptimizationItem(
            id = "background_scans",
            section = OptSection.BACKGROUND,
            titleRes = R.string.opt_scans_title,
            descRes = R.string.opt_scans_desc,
            moreRes = R.string.opt_scans_more,
            tweaks = listOf(
                SettingTweak("global", "wifi_scan_always_enabled", "0"),
                SettingTweak("global", "ble_scan_always_enabled", "0"),
                // "Turn Wi-Fi on near saved networks" also needs scanning.
                SettingTweak("global", "wifi_wakeup_enabled", "0"),
            ),
        ),
        OptimizationItem(
            id = "duraspeed_off",
            section = OptSection.BACKGROUND,
            titleRes = R.string.opt_duraspeed_title,
            descRes = R.string.opt_duraspeed_desc,
            moreRes = R.string.opt_duraspeed_more,
            // MediaTek DuraSpeed (KPA, Air Mini) kills background apps while a game runs. Its switch
            // writes this key to both namespaces, and `dumpsys duraspeed status` follows a shell
            // write (KPA). Stock firmware has no key, but deleting it leaves the service
            // off, so undo writes 1.
            tweaks = listOf("global", "system").map {
                SettingTweak(it, "setting.duraspeed.enabled", "0", pkg = "com.mediatek.duraspeed", unsetValue = "1")
            },
            extra = true,
        ),
        OptimizationItem(
            id = "telephony_services",
            section = OptSection.TELEPHONY,
            titleRes = R.string.opt_telephony_title,
            descRes = R.string.opt_telephony_desc,
            moreRes = R.string.opt_telephony_more,
            tweaks = listOf(SettingTweak("global", "mobile_data_always_on", "0")) +
                telephonyApps.map(::turnOff),
            // Persistent processes (uceShimService…) only go away after a reboot.
            needsReboot = true,
            requirement = Requirement.NO_TELEPHONY,
            extra = true,
        ),
        OptimizationItem(
            id = "connectivity_engine",
            section = OptSection.TELEPHONY,
            titleRes = R.string.opt_cne_title,
            descRes = R.string.opt_cne_desc,
            moreRes = R.string.opt_cne_more,
            tweaks = listOf(turnOff("com.qualcomm.qti.cne")),
            needsReboot = true,
            requirement = Requirement.NO_TELEPHONY,
            extra = true,
        ),
        OptimizationItem(
            id = "telemetry",
            section = OptSection.BACKGROUND,
            titleRes = R.string.opt_telemetry_title,
            descRes = R.string.opt_telemetry_desc,
            tweaks = listOf(
                SettingTweak("secure", "send_action_app_error", "0"),
                SettingTweak("system", "send_security_reports", "0"),
            ),
        ),
        OptimizationItem(
            id = "disable_apps",
            section = OptSection.SYSTEM,
            titleRes = R.string.opt_disable_apps_title,
            descRes = R.string.opt_disable_apps_desc,
            moreRes = R.string.opt_disable_apps_more,
            tweaks = disabledApps.map(::turnOff),
        ),
        OptimizationItem(
            id = "keep_ram",
            section = OptSection.SYSTEM,
            titleRes = R.string.opt_keep_ram_title,
            descRes = R.string.opt_keep_ram_desc,
            moreRes = R.string.opt_keep_ram_more,
            tweaks = listOf(turnOff(PASR)),
            needsReboot = true,
        ),
        OptimizationItem(
            id = "background_jobs",
            section = OptSection.SYSTEM,
            titleRes = R.string.opt_jobs_title,
            descRes = R.string.opt_jobs_desc,
            moreRes = R.string.opt_jobs_more,
            tweaks = listOf(
                SettingTweak("global", "master_sync_allow_background_in_battery_saver", "0"),
                SettingTweak("global", "job_scheduler_quota_controller_max_job_count_bg", "3"),
                SettingTweak(
                    "global",
                    "alarm_manager_constants",
                    "allow_while_idle_short_time=10000,allow_while_idle_long_time=20000",
                ),
            ),
        ),
        OptimizationItem(
            id = "ota_auto_update",
            section = OptSection.SYSTEM,
            titleRes = R.string.opt_ota_title,
            descRes = R.string.opt_ota_desc,
            tweaks = listOf(SettingTweak("global", "ota_disable_automatic_update", "1")),
        ),
        OptimizationItem(
            id = "captive_portal",
            section = OptSection.SYSTEM,
            titleRes = R.string.opt_captive_title,
            descRes = R.string.opt_captive_desc,
            moreRes = R.string.opt_captive_more,
            tweaks = listOf(SettingTweak("global", "captive_portal_mode", "2")),
        ),
        OptimizationItem(
            id = "fast_animations",
            section = OptSection.SYSTEM,
            titleRes = R.string.opt_animations_title,
            descRes = R.string.opt_animations_desc,
            moreRes = R.string.opt_animations_more,
            tweaks = listOf(
                SettingTweak("global", "window_animation_scale", "0.5"),
                SettingTweak("global", "transition_animation_scale", "0.5"),
                SettingTweak("global", "animator_duration_scale", "0.5"),
            ),
            extra = true,
        ),
        OptimizationItem(
            id = "no_charger_wake",
            section = OptSection.SYSTEM,
            titleRes = R.string.opt_charger_wake_title,
            descRes = R.string.opt_charger_wake_desc,
            moreRes = R.string.opt_charger_wake_more,
            // Theater mode: PowerManager skips the plug/unplug wake-up (config_unplugTurnsOnScreen
            // is on in every AYANEO firmware). The power button and the fingerprint still wake
            // (Pocket ACE, Micro Classic); other wake keys and FLAG_TURN_SCREEN_ON (alarms, calls)
            // do not, so it stays out of "Apply all".
            tweaks = listOf(SettingTweak("global", "theater_mode_on", "1")),
            extra = true,
            inApplyAll = false,
        ),
        OptimizationItem(
            id = "app_freezer",
            section = OptSection.PERFORMANCE,
            titleRes = R.string.opt_freezer_title,
            descRes = R.string.opt_freezer_desc,
            tweaks = listOf(SettingTweak("global", "cached_apps_freezer", "enabled")),
            needsReboot = true,
            requirement = Requirement.CGROUP_FREEZER,
        ),
        OptimizationItem(
            id = "fifo_ui",
            section = OptSection.PERFORMANCE,
            titleRes = R.string.opt_fifo_title,
            descRes = R.string.opt_fifo_desc,
            tweaks = listOf(PropTweak("sys.use_fifo_ui", "1")),
            volatile = true,
            requirement = Requirement.ROOT,
        ),
        OptimizationItem(
            id = "phantom_processes",
            section = OptSection.PERFORMANCE,
            titleRes = R.string.opt_phantom_title,
            descRes = R.string.opt_phantom_desc,
            moreRes = R.string.opt_phantom_more,
            tweaks = listOf(
                // Developer option "Disable child process restrictions" (Android 12L+).
                SettingTweak("global", "settings_enable_monitor_phantom_procs", "false", sdk = 32..Int.MAX_VALUE),
                // Android 12 has no setting, only the flag (seen as 32 on the Konkr Pocket Advance).
                DeviceConfigTweak("activity_manager", "max_phantom_processes", "2147483647", sdk = 31..31),
            ),
            // The Android 12 device_config flag was back to null after a reboot on the KPA.
            volatile = true,
            extra = true,
        ),
        OptimizationItem(
            id = "speed_compile",
            section = OptSection.PERFORMANCE,
            titleRes = R.string.opt_speed_compile_title,
            descRes = R.string.opt_speed_compile_desc,
            moreRes = R.string.opt_speed_compile_more,
            tweaks = listOf(
                PropTweak("pm.dexopt.install", "speed"),
                PropTweak("pm.dexopt.install-bulk", "speed"),
                // Not pm.dexopt.bg-dexopt: the background job also compiles debloated apps, and at
                // speed they take hundreds of MB. Apps already at speed are not downgraded by it.
            ),
            volatile = true,
            requirement = Requirement.ROOT,
        ),
    )

    /**
     * Fixes for specific models (Remove Nav Bar, Screen Ghosting Fix…). They use the same
     * apply/undo/snapshot machinery, so they also re-apply at boot.
     */
    val deviceFixes: List<OptimizationItem> = listOf(
        OptimizationItem(
            id = "hide_navbar",
            section = OptSection.DEVICE_FIX,
            titleRes = R.string.fix_navbar_title,
            descRes = R.string.fix_navbar_desc,
            moreRes = R.string.fix_navbar_more,
            // Gesture navigation draws no bar on the Micro 2 (Android 13). `policy_control
            // immersive.full=*` no longer exists since Android 11.
            tweaks = listOf(
                OverlayTweak(
                    overlay = "com.android.internal.systemui.navbar.gestural",
                    undoOverlay = "com.android.internal.systemui.navbar.threebutton",
                ),
            ),
            deviceFix = true,
        ),
        OptimizationItem(
            id = "screen_ghosting",
            section = OptSection.DEVICE_FIX,
            titleRes = R.string.fix_ghosting_title,
            descRes = R.string.fix_ghosting_desc,
            moreRes = R.string.fix_ghosting_more,
            // The overlay switch helps both panels; nothing in AOSP reads the persist.sys.sf.* props of
            // the scripts going around. The swap interval only where Adreno's driver reads it, with root.
            // Overlays last: apply's exit status is its own, so a refusal still leads to the manual step.
            tweaks = listOf(EglSwapIntervalTweak, DisableHwOverlaysTweak),
            volatile = true,
            deviceFix = true,
            manualSettingsAction = android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
            manualStepsOnRes = R.string.fix_ghosting_manual_on,
            manualStepsOffRes = R.string.fix_ghosting_manual_off,
        ),
        OptimizationItem(
            id = "vsync_fix",
            section = OptSection.DEVICE_FIX,
            titleRes = R.string.fix_vsync_title,
            descRes = R.string.fix_vsync_desc,
            moreRes = R.string.fix_vsync_more,
            tweaks = listOf(VsyncKickTweak),
            volatile = true,
            requirement = Requirement.ROOT,
            deviceFix = true,
        ),
        OptimizationItem(
            id = "controller_sleep",
            section = OptSection.DEVICE_FIX,
            titleRes = R.string.fix_controller_sleep_title,
            descRes = R.string.fix_controller_sleep_desc,
            moreRes = R.string.fix_controller_sleep_more,
            // Each is left out where its switch is missing; the pin also without root.
            tweaks = listOf(ControllerSleepTweak, ControllerPinTweak),
            volatile = true,
            // Costs battery while the controller is kept: about 2% per hour on the S2 Pro, 4-5% on the Micro Classic.
            inApplyAll = false,
            deviceFix = true,
        ),
        OptimizationItem(
            id = "aya_equalizer",
            section = OptSection.DEVICE_FIX,
            titleRes = R.string.fix_aya_eq_title,
            descRes = R.string.fix_aya_eq_desc,
            moreRes = R.string.fix_aya_eq_more,
            tweaks = listOf(AyaEqualizerTweak),
            deviceFix = true,
        ),
    )

    val items: List<OptimizationItem> = baseItems + deviceFixes

    fun byId(id: String) = items.firstOrNull { it.id == id }
}
