package com.planmeasure.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastDeviceStorageTest {

    @Test
    fun readsLegacyVerifiedKey() {
        val decoded = RememberedDevicePrefs.decode(
            mapOf(
                RememberedDevicePrefs.KEY_ADDRESS to ADDRESS,
                RememberedDevicePrefs.KEY_NAME to "Sniper 80",
                RememberedDevicePrefs.KEY_PROTOCOL to CbbbAsciiProtocol.id,
                RememberedDevicePrefs.LEGACY_KEY_VERIFIED to true,
            ),
        )

        assertEquals(
            RememberedDevice(
                address = ADDRESS,
                name = "Sniper 80",
                protocolId = CbbbAsciiProtocol.id,
                protocolConfirmed = true,
            ),
            decoded,
        )
    }

    @Test
    fun currentKeyTakesPrecedenceOverLegacyKey() {
        val decoded = RememberedDevicePrefs.decode(
            mapOf(
                RememberedDevicePrefs.KEY_ADDRESS to ADDRESS,
                RememberedDevicePrefs.KEY_PROTOCOL_CONFIRMED to false,
                RememberedDevicePrefs.LEGACY_KEY_VERIFIED to true,
            ),
        )

        assertEquals(false, decoded?.protocolConfirmed)
    }

    @Test
    fun missingConfirmationKeysLoadAsUnconfirmed() {
        val decoded = RememberedDevicePrefs.decode(
            mapOf(RememberedDevicePrefs.KEY_ADDRESS to ADDRESS),
        )

        assertEquals(
            RememberedDevice(address = ADDRESS, name = null),
            decoded,
        )
    }

    @Test
    fun ignoresEntriesWithoutAddress() {
        val decoded = RememberedDevicePrefs.decode(
            mapOf(RememberedDevicePrefs.LEGACY_KEY_VERIFIED to true),
        )

        assertNull(decoded)
    }

    @Test
    fun savesCurrentKeyAndRoundTrips() {
        val device = RememberedDevice(
            address = ADDRESS,
            name = null,
            protocolId = CbbbAsciiProtocol.id,
            protocolConfirmed = true,
        )

        val encoded = RememberedDevicePrefs.encode(device)

        assertTrue(encoded.containsKey(RememberedDevicePrefs.KEY_PROTOCOL_CONFIRMED))
        assertFalse(encoded.containsKey(RememberedDevicePrefs.LEGACY_KEY_VERIFIED))
        assertEquals(device, RememberedDevicePrefs.decode(encoded))
    }

    private companion object {
        const val ADDRESS = "AA:BB:CC:DD:EE:FF"
    }
}
