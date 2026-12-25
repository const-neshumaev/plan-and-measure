package com.planmeasure.ble

import android.content.Context

/**
 * A device whose measurement protocol was confirmed by at least one decoded frame.
 *
 * The flag is not an authentication result: compatible devices cannot be distinguished without
 * bonding or a signature in the protocol (ADR 0055).
 */
data class RememberedDevice(
    val address: String,
    val name: String?,
    val protocolId: String? = null,
    val protocolConfirmed: Boolean = false,
)

/**
 * Remembers the last measurement device with a confirmed protocol so the session can be restored
 * after the link is lost or the app is restarted.
 *
 * Only devices that sent at least one decoded measurement outside a research experiment are
 * stored as confirmed (ADR 0053, 0055). A stale address from an older release loads as unconfirmed
 * and is ignored by auto-reconnect.
 */
class LastDeviceStorage(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun load(): RememberedDevice? = RememberedDevicePrefs.decode(prefs.all)

    fun save(device: RememberedDevice) {
        val editor = prefs.edit().clear()
        for ((key, value) in RememberedDevicePrefs.encode(device)) {
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is String -> editor.putString(key, value)
                null -> Unit
            }
        }
        editor.apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val FILE_NAME = "last_device"
    }
}

/**
 * Pure mapping between [RememberedDevice] and preference entries.
 *
 * Kept separate from Android preferences so compatibility with the legacy `verified` key is
 * covered by unit tests.
 */
internal object RememberedDevicePrefs {
    const val KEY_ADDRESS = "address"
    const val KEY_NAME = "name"
    const val KEY_PROTOCOL = "protocol"
    const val KEY_PROTOCOL_CONFIRMED = "protocol_confirmed"
    const val LEGACY_KEY_VERIFIED = "verified"

    fun decode(values: Map<String, *>): RememberedDevice? {
        val address = values[KEY_ADDRESS] as? String ?: return null
        val confirmed = (values[KEY_PROTOCOL_CONFIRMED] as? Boolean)
            ?: (values[LEGACY_KEY_VERIFIED] as? Boolean)
            ?: false
        return RememberedDevice(
            address = address,
            name = values[KEY_NAME] as? String,
            protocolId = values[KEY_PROTOCOL] as? String,
            protocolConfirmed = confirmed,
        )
    }

    fun encode(device: RememberedDevice): Map<String, Any?> = mapOf(
        KEY_ADDRESS to device.address,
        KEY_NAME to device.name,
        KEY_PROTOCOL to device.protocolId,
        KEY_PROTOCOL_CONFIRMED to device.protocolConfirmed,
    )
}
