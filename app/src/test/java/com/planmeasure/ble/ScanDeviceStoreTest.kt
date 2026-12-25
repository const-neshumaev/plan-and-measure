package com.planmeasure.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ScanDeviceStoreTest {

    @Test
    fun updatesExistingAddressInPlace() {
        val store = ScanDeviceStore(maxDevices = 3, staleAfterMs = 20_000L)
        store.put(item("A", rssi = -80), nowMs = 0L)
        store.put(item("B", rssi = -60), nowMs = 0L)

        store.put(item("A", rssi = -40), nowMs = 1_000L)

        assertEquals(
            listOf("A", "B"),
            store.items().map { it.address },
        )
        assertEquals(-40, store.items().first().rssi)
        assertEquals(2, store.size)
    }

    @Test
    fun keepsNameAndAdvertisingDataWhenLaterPacketIsSparse() {
        val service = BleUuids.RANGEFINDER_SERVICE
        val store = ScanDeviceStore(maxDevices = 3, staleAfterMs = 20_000L)
        store.put(
            item(
                "A",
                rssi = -70,
                name = "Sniper 80",
                serviceUuids = listOf(service),
                manufacturer = "0x1234=AA BB",
            ),
            nowMs = 0L,
        )

        store.put(
            item(
                "A",
                rssi = -55,
                name = null,
                manufacturer = null,
            ),
            nowMs = 1_000L,
        )

        val merged = store.items().single()
        assertEquals("Sniper 80", merged.name)
        assertEquals(listOf(service), merged.serviceUuids)
        assertEquals("0x1234=AA BB", merged.manufacturer)
        assertEquals(-55, merged.rssi)
    }

    @Test
    fun mergesServiceUuidsAndAcceptsNewerName() {
        val firstService = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        val secondService = BleUuids.RANGEFINDER_SERVICE
        val store = ScanDeviceStore(maxDevices = 3, staleAfterMs = 20_000L)
        store.put(
            item("A", name = "Old name", serviceUuids = listOf(firstService)),
            nowMs = 0L,
        )

        store.put(
            item("A", name = "Sniper 80", serviceUuids = listOf(secondService)),
            nowMs = 1_000L,
        )

        val merged = store.items().single()
        assertEquals("Sniper 80", merged.name)
        assertEquals(listOf(firstService, secondService), merged.serviceUuids)
    }

    @Test
    fun shortenedNameDoesNotReplaceCompleteName() {
        val store = ScanDeviceStore(maxDevices = 3, staleAfterMs = 20_000L)
        store.put(item("A", name = "Sniper 80"), nowMs = 0L)

        store.put(item("A", name = "Sniper"), nowMs = 1_000L)

        assertEquals("Sniper 80", store.items().single().name)
    }

    @Test
    fun dropsDevicesNotSeenForStaleTimeout() {
        val store = ScanDeviceStore(maxDevices = 3, staleAfterMs = 20_000L)
        store.put(item("A"), nowMs = 0L)
        store.put(item("B"), nowMs = 5_000L)

        assertFalse(store.pruneStale(nowMs = 19_999L))
        assertEquals(2, store.size)

        assertTrue(store.pruneStale(nowMs = 20_000L))
        assertEquals(listOf("B"), store.items().map { it.address })
    }

    @Test
    fun refreshesLastSeenWhenDeviceReappears() {
        val store = ScanDeviceStore(maxDevices = 3, staleAfterMs = 20_000L)
        store.put(item("A"), nowMs = 0L)

        store.put(item("A"), nowMs = 10_000L)

        assertFalse(store.pruneStale(nowMs = 29_999L))
        assertEquals(listOf("A"), store.items().map { it.address })
        assertTrue(store.pruneStale(nowMs = 30_000L))
        assertTrue(store.items().isEmpty())
    }

    @Test
    fun prunesStaleEntriesBeforeEvictingFreshOnes() {
        val store = ScanDeviceStore(maxDevices = 2, staleAfterMs = 20_000L)
        store.put(item("stale-strong", rssi = -30), nowMs = 0L)
        store.put(item("fresh-weak", rssi = -90), nowMs = 10_000L)

        store.put(item("new"), nowMs = 25_000L)

        assertEquals(listOf("fresh-weak", "new"), store.items().map { it.address })
    }

    @Test
    fun evictsWeakestNonRangefinderBeforeRangefinderHint() {
        val store = ScanDeviceStore(maxDevices = 3, staleAfterMs = 20_000L)
        store.put(rangefinder("rangefinder", rssi = -95), nowMs = 0L)
        store.put(item("strong", rssi = -40), nowMs = 1_000L)
        store.put(item("weak", rssi = -80), nowMs = 2_000L)

        store.put(item("medium", rssi = -60), nowMs = 3_000L)

        assertEquals(
            listOf("rangefinder", "strong", "medium"),
            store.items().map { it.address },
        )
    }

    @Test
    fun evictsOldestAmongEqualRssi() {
        val store = ScanDeviceStore(maxDevices = 2, staleAfterMs = 20_000L)
        store.put(item("older", rssi = -70), nowMs = 1_000L)
        store.put(item("newer", rssi = -70), nowMs = 2_000L)

        store.put(item("incoming", rssi = -70), nowMs = 3_000L)

        assertEquals(
            listOf("newer", "incoming"),
            store.items().map { it.address },
        )
    }

    @Test
    fun evictsWeakestRangefinderWhenAllDevicesHaveHints() {
        val store = ScanDeviceStore(maxDevices = 2, staleAfterMs = 20_000L)
        store.put(rangefinder("weak", rssi = -90), nowMs = 0L)
        store.put(rangefinder("strong", rssi = -40), nowMs = 0L)

        store.put(rangefinder("medium", rssi = -60), nowMs = 1_000L)

        assertEquals(
            listOf("strong", "medium"),
            store.items().map { it.address },
        )
    }

    @Test
    fun doesNotEvictRangefinderForNonRangefinderWhenAllDevicesHaveHints() {
        val store = ScanDeviceStore(maxDevices = 2, staleAfterMs = 20_000L)
        store.put(rangefinder("weak", rssi = -90), nowMs = 0L)
        store.put(rangefinder("strong", rssi = -40), nowMs = 0L)

        store.put(item("other", rssi = -10), nowMs = 1_000L)

        assertEquals(
            listOf("weak", "strong"),
            store.items().map { it.address },
        )
    }

    @Test
    fun neverGrowsBeyondTheDeviceLimit() {
        val store = ScanDeviceStore(maxDevices = 200, staleAfterMs = 20_000L)

        repeat(1_000) { index ->
            store.put(item("device-$index"), nowMs = index.toLong())
        }

        assertEquals(200, store.size)
        assertEquals(200, store.items().size)
    }

    @Test
    fun clearRemovesAllDevices() {
        val store = ScanDeviceStore(maxDevices = 3, staleAfterMs = 20_000L)
        store.put(item("A"), nowMs = 0L)

        store.clear()

        assertEquals(0, store.size)
        assertTrue(store.items().isEmpty())
    }

    private fun item(
        address: String,
        rssi: Int = -70,
        name: String? = "TV",
        serviceUuids: List<UUID> = emptyList(),
        manufacturer: String? = null,
    ): ScanItem = ScanItem(
        address = address,
        name = name,
        rssi = rssi,
        serviceUuids = serviceUuids,
        manufacturer = manufacturer,
        raw = null,
        connectable = true,
    )

    private fun rangefinder(
        address: String,
        rssi: Int = -70,
    ): ScanItem = item(
        address = address,
        rssi = rssi,
        name = "Sniper 80",
        serviceUuids = listOf(BleUuids.RANGEFINDER_SERVICE),
    )
}
