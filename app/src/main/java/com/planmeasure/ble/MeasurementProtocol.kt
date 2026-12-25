package com.planmeasure.ble

import com.planmeasure.protocol.DistanceFrame
import com.planmeasure.protocol.FrameCodec
import java.util.UUID

/**
 * One way of receiving measurements from a BLE device.
 *
 * A protocol owns three things: the advertising hints used to highlight the device before a
 * connection, the GATT shape that proves the device is compatible, and the decoder for the
 * notifications of [measurementCharacteristic].
 *
 * Protocols are found by [MeasurementProtocols] after service discovery. The current connection
 * never writes to the device to guess a protocol: an unknown device simply has no protocol.
 */
interface MeasurementProtocol {

    /** Stable identifier stored with the remembered device and written to research reports. */
    val id: String

    /** Characteristic whose notifications carry completed measurements. */
    val measurementCharacteristic: UUID

    /** Service UUIDs that hint at this protocol in advertising data. */
    val advertisedServiceUuids: Set<UUID>
        get() = emptySet()

    /** Name fragments that hint at this protocol in advertising data. */
    val nameHints: List<String>
        get() = emptyList()

    /** True when [state] has the GATT shape this protocol needs. */
    fun matches(state: GattState): Boolean

    /** Decodes one notification payload, or returns `null` when it is not a measurement. */
    fun decode(value: ByteArray): DistanceFrame?
}

/** Result of decoding a notification with exactly one matching protocol. */
data class DecodedMeasurement(
    val protocol: MeasurementProtocol,
    val frame: DistanceFrame,
)

/**
 * Registry of the protocols the app currently understands.
 *
 * Selection is based on the connected GATT profile, not on a model allowlist, so a compatible
 * device from another brand works without a new build as soon as its profile is described here.
 */
object MeasurementProtocols {

    val all: List<MeasurementProtocol> = listOf(CbbbAsciiProtocol)

    fun byId(id: String): MeasurementProtocol? = all.firstOrNull { it.id == id }

    /** Protocols whose GATT shape is present in [state]. */
    fun candidates(state: GattState): List<MeasurementProtocol> =
        all.filter { it.matches(state) }

    /** True when advertising data looks like a device any known protocol may serve. */
    fun advertisesDevice(item: ScanItem): Boolean = all.any { protocol ->
        protocol.advertisedServiceUuids.any { it in item.serviceUuids } ||
            protocol.nameHints.any { hint ->
                item.name?.contains(hint, ignoreCase = true) == true
            }
    }

    /**
     * Decodes [value] with the candidates that listen to [characteristic].
     *
     * Returns a result only when exactly one candidate recognises the frame. A frame claimed by
     * several protocols is ambiguous and is dropped instead of being stored as a wrong length.
     */
    fun decode(
        candidates: List<MeasurementProtocol>,
        characteristic: UUID,
        value: ByteArray,
    ): DecodedMeasurement? = candidates
        .filter { it.measurementCharacteristic == characteristic }
        .mapNotNull { protocol ->
            protocol.decode(value)?.let { DecodedMeasurement(protocol, it) }
        }
        .singleOrNull()

    /**
     * Characteristics a normal measurement session must subscribe to.
     *
     * A uniquely selected protocol limits subscriptions to its measurement characteristic.
     * While the profile is ambiguous, only measurement characteristics of the GATT candidates
     * are used. Other notifiable characteristics are reserved for explicit BLE Lab experiments
     * (ADR 0055).
     */
    fun measurementSubscriptionCharacteristics(
        state: GattState,
        selectedProtocolId: String?,
    ): List<UUID> {
        val protocols = if (selectedProtocolId != null) {
            listOfNotNull(byId(selectedProtocolId))
        } else {
            candidates(state)
        }
        return subscriptionCharacteristics(state.allCharacteristics, protocols)
    }
}

internal fun subscriptionCharacteristics(
    characteristics: List<GattCharInfo>,
    protocols: List<MeasurementProtocol>,
): List<UUID> {
    val measurementUuids = protocols.mapTo(HashSet()) { it.measurementCharacteristic }
    return characteristics
        .filter { it.canSubscribe && it.uuid in measurementUuids }
        .map { it.uuid }
        .distinct()
}

/** The OEM ASCII frame layout of the Instrumax Sniper family and likely rebadged units. */
object CbbbAsciiProtocol : MeasurementProtocol {

    override val id: String = "oem-cbbb-ascii-v1"

    override val measurementCharacteristic: UUID = BleUuids.MEASUREMENT_CHARACTERISTIC

    override val advertisedServiceUuids: Set<UUID> = setOf(BleUuids.RANGEFINDER_SERVICE)

    override val nameHints: List<String> = listOf("sniper")

    override fun matches(state: GattState): Boolean =
        state.services.any { service ->
            service.uuid == BleUuids.RANGEFINDER_SERVICE &&
                service.characteristics.any { characteristic ->
                    characteristic.uuid == measurementCharacteristic && characteristic.canSubscribe
                }
        }

    override fun decode(value: ByteArray): DistanceFrame? = FrameCodec.decode(value)
}
