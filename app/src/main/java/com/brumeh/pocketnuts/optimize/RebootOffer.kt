package com.brumeh.pocketnuts.optimize

import kotlinx.coroutines.delay

/**
 * Which reboot-only items wait for a reboot. Each one's status before the user first changed it in this boot
 * is kept with that boot's key (the kernel's boot_id, else `BOOT_COUNT`); it is pending while its status differs
 * from that. Another boot means none pending.
 * The boot re-apply goes around this: an item it puts back is not pending, so no line stays forever where a
 * firmware brings the packages back on every boot.
 */
object RebootPending {
    /** The saved statuses, or none when they were saved in another boot. */
    fun base(savedBoot: String?, boot: String, saved: Set<String>): Map<String, ItemStatus> =
        if (savedBoot != boot) emptyMap()
        else saved.mapNotNull { e ->
            val (id, st) = e.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
            ItemStatus.entries.firstOrNull { it.name == st }?.let { id to it }
        }.toMap()

    /** Only the first change of a boot sets an item's status; a second one compares with the same. */
    fun noted(base: Map<String, ItemStatus>, id: String, before: ItemStatus): Map<String, ItemStatus> =
        if (id in base) base else base + (id to before)

    fun encode(base: Map<String, ItemStatus>): Set<String> = base.map { "${it.key}=${it.value.name}" }.toSet()

    fun pending(base: Map<String, ItemStatus>, items: List<ItemState>): Set<String> =
        items.filter { s -> s.item.needsReboot && base[s.item.id].let { it != null && it != s.status } }.map { it.item.id }.toSet()

    const val BOOT_ID = "/proc/sys/kernel/random/boot_id"

    /** The boot_id read from [BOOT_ID], or null when nothing like one came back. */
    fun bootId(raw: String?): String? = raw?.trim()?.lowercase()?.takeIf { Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}").matches(it) }

    /** Android writes some of these changes about 10 s later; a reboot before that loses them (Pocket S). */
    const val SETTLE_MS = 15_000L

    /** After `svc power reboot`, still running this long later: it did not reboot. */
    const val STILL_ON_MS = 15_000L

    fun settleWait(lastChange: Long, now: Long): Long = (lastChange + SETTLE_MS - now).coerceIn(0, SETTLE_MS)

    /**
     * Waits until [SETTLE_MS] after the last change ([lastChange], [now]: elapsed realtime), then runs [reboot]
     * (false: refused). Returns only when the device did not reboot; cancelling it (the page left) before the
     * wait ends never reboots.
     */
    suspend fun rebootWhenSettled(lastChange: Long, now: Long, reboot: suspend () -> Boolean) {
        delay(settleWait(lastChange, now))
        if (reboot()) delay(STILL_ON_MS)
    }
}
