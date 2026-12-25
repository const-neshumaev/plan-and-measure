package com.planmeasure.ble

/**
 * Bounded snapshot of devices discovered by a BLE scan.
 *
 * Devices that have not been seen for [staleAfterMs] are dropped. When the list is full,
 * devices without known protocol hints are evicted before hinted devices, weakest RSSI and
 * then oldest last-seen first; a non-hinted device is not added at all when every slot is
 * occupied by hinted devices. Time is passed in by the caller so the policy is pure and
 * testable without Android.
 */
class ScanDeviceStore(
    private val maxDevices: Int = DEFAULT_MAX_DEVICES,
    private val staleAfterMs: Long = DEFAULT_STALE_AFTER_MS,
) {

    init {
        require(maxDevices > 0) { "maxDevices must be positive" }
        require(staleAfterMs > 0) { "staleAfterMs must be positive" }
    }

    private data class Entry(val item: ScanItem, val lastSeenMs: Long)

    private val entries = LinkedHashMap<String, Entry>()

    val size: Int
        get() = entries.size

    /** Adds or updates [item], evicting stale or weakest devices when the list is full. */
    fun put(item: ScanItem, nowMs: Long) {
        pruneStale(nowMs)
        if (entries.containsKey(item.address)) {
            // Update in place so rows do not jump while the user is tapping Connect.
            entries[item.address] = Entry(item, nowMs)
            return
        }
        while (entries.size >= maxDevices) {
            if (!evictOne(allowRangefinder = item.looksLikeRangefinder())) return
        }
        entries[item.address] = Entry(item, nowMs)
    }

    /** Removes devices not seen for at least [staleAfterMs]; returns true when anything changed. */
    fun pruneStale(nowMs: Long): Boolean {
        var changed = false
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if (nowMs - entry.lastSeenMs >= staleAfterMs) {
                iterator.remove()
                changed = true
            }
        }
        return changed
    }

    /** Current devices in discovery order. */
    fun items(): List<ScanItem> = entries.values.map { it.item }

    fun clear() {
        entries.clear()
    }

    private fun evictOne(allowRangefinder: Boolean): Boolean {
        val nonRangefinders = entries.values.filterNot { it.item.looksLikeRangefinder() }
        val candidates = when {
            nonRangefinders.isNotEmpty() -> nonRangefinders
            allowRangefinder -> entries.values.toList()
            else -> return false
        }
        val victim = candidates.minWithOrNull(
            compareBy<Entry> { it.item.rssi }.thenBy { it.lastSeenMs },
        ) ?: return false
        entries.remove(victim.item.address)
        return true
    }

    companion object {
        const val DEFAULT_MAX_DEVICES = 200
        const val DEFAULT_STALE_AFTER_MS = 20_000L
    }
}
