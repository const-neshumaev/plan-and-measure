package com.planmeasure.ble

import android.content.Context

/** A device that has confirmed measurement support at least once. */
data class RememberedDevice(
    val address: String,
    val name: String?,
    val protocolId: String? = null,
    val verified: Boolean = false,
)

/**
 * Remembers the last confirmed measurement device so the session can be restored after the link
 * is lost or the app is restarted.
 *
 * Only devices that sent at least one decoded measurement outside a research experiment are
 * stored as verified (ADR 0053). A stale address from an older release loads as unverified and is
 * ignored by auto-reconnect.
 */
class LastDeviceStorage(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun load(): RememberedDevice? {
        val address = prefs.getString(KEY_ADDRESS, null) ?: return null
        return RememberedDevice(
            address = address,
            name = prefs.getString(KEY_NAME, null),
            protocolId = prefs.getString(KEY_PROTOCOL, null),
            verified = prefs.getBoolean(KEY_VERIFIED, false),
        )
    }

    fun save(device: RememberedDevice) {
        prefs.edit()
            .putString(KEY_ADDRESS, device.address)
            .putString(KEY_NAME, device.name)
            .putString(KEY_PROTOCOL, device.protocolId)
            .putBoolean(KEY_VERIFIED, device.verified)
            .apply()
    }

    private companion object {
        const val FILE_NAME = "last_device"
        const val KEY_ADDRESS = "address"
        const val KEY_NAME = "name"
        const val KEY_PROTOCOL = "protocol"
        const val KEY_VERIFIED = "verified"
    }
}
