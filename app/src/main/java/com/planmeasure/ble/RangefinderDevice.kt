package com.planmeasure.ble

/**
 * Best-effort advertising hint used to highlight likely measurement devices.
 *
 * The hint comes from the registered protocols, so a new protocol also highlights its devices
 * before a connection is made. It never decides whether measurements are supported: only the
 * GATT profile and a decoded frame do that.
 */
fun ScanItem.looksLikeRangefinder(): Boolean = MeasurementProtocols.advertisesDevice(this)
