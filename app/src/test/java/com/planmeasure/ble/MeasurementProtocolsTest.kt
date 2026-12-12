package com.planmeasure.ble

import com.planmeasure.protocol.DistanceFrame
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementProtocolsTest {

    @Test
    fun matchesCbbbProfile() {
        val state = state(
            service = BleUuids.RANGEFINDER_SERVICE,
            characteristic = BleUuids.MEASUREMENT_CHARACTERISTIC,
            properties = PROPERTY_NOTIFY,
        )

        assertEquals(listOf(CbbbAsciiProtocol), MeasurementProtocols.candidates(state))
    }

    @Test
    fun ignoresProfileWithoutMeasurementCharacteristic() {
        val state = state(
            service = BleUuids.RANGEFINDER_SERVICE,
            characteristic = UUID.randomUUID(),
            properties = PROPERTY_NOTIFY,
        )

        assertTrue(MeasurementProtocols.candidates(state).isEmpty())
    }

    @Test
    fun ignoresMeasurementCharacteristicThatCannotNotify() {
        val state = state(
            service = BleUuids.RANGEFINDER_SERVICE,
            characteristic = BleUuids.MEASUREMENT_CHARACTERISTIC,
            properties = PROPERTY_READ,
        )

        assertTrue(MeasurementProtocols.candidates(state).isEmpty())
    }

    @Test
    fun decodesFrameByProtocolId() {
        val frame = CbbbAsciiProtocol.decode(frame("D1.763m"))

        assertNotNull(frame)
        assertEquals(1.763, frame!!.normalizedValue, 1e-9)
    }

    @Test
    fun advertisementHintsFindServiceAndName() {
        assertTrue(MeasurementProtocols.advertisesDevice(item(serviceUuids = listOf(BleUuids.RANGEFINDER_SERVICE))))
        assertTrue(MeasurementProtocols.advertisesDevice(item(name = "Instrumax Sniper 80 Plus")))
        assertTrue(!MeasurementProtocols.advertisesDevice(item(name = "Samsung TV")))
    }

    @Test
    fun dropsFrameClaimedByTwoProtocols() {
        val character = BleUuids.MEASUREMENT_CHARACTERISTIC
        val first = FakeProtocol("first", character, accepts = true)
        val second = FakeProtocol("second", character, accepts = true)

        assertNull(MeasurementProtocols.decode(listOf(first, second), character, frame("D1.763m")))
    }

    @Test
    fun selectsTheOnlyProtocolThatRecognisesFrame() {
        val character = BleUuids.MEASUREMENT_CHARACTERISTIC
        val first = FakeProtocol("first", character, accepts = false)
        val second = FakeProtocol("second", character, accepts = true)

        val decoded = MeasurementProtocols.decode(listOf(first, second), character, frame("D1.763m"))

        assertNotNull(decoded)
        assertEquals("second", decoded!!.protocol.id)
    }

    private fun state(service: UUID, characteristic: UUID, properties: Int): GattState = GattState(
        connected = true,
        services = listOf(
            GattServiceInfo(
                uuid = service,
                characteristics = listOf(
                    GattCharInfo(
                        uuid = characteristic,
                        properties = properties,
                        descriptorUuids = emptyList(),
                    ),
                ),
            ),
        ),
    )

    private fun item(
        name: String? = null,
        serviceUuids: List<UUID> = emptyList(),
    ): ScanItem = ScanItem(
        address = "AA:BB:CC:DD:EE:FF",
        name = name,
        rssi = -50,
        serviceUuids = serviceUuids,
        manufacturer = null,
        raw = null,
        connectable = true,
    )

    private fun frame(text: String): ByteArray = text.padEnd(16, ' ').toByteArray(Charsets.US_ASCII)

    private class FakeProtocol(
        override val id: String,
        override val measurementCharacteristic: UUID,
        private val accepts: Boolean,
    ) : MeasurementProtocol {

        override fun matches(state: GattState): Boolean = true

        override fun decode(value: ByteArray): DistanceFrame? =
            if (accepts) CbbbAsciiProtocol.decode(value) else null
    }

    private companion object {
        const val PROPERTY_READ = 0x02
        const val PROPERTY_NOTIFY = 0x10
    }
}
