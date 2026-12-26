package com.planmeasure

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.os.Build
import android.os.SystemClock
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.planmeasure.ble.BleGattClient
import com.planmeasure.ble.BlePermissions
import com.planmeasure.ble.BleScanner
import com.planmeasure.ble.BleUtils
import com.planmeasure.ble.BleUuids
import com.planmeasure.ble.GattState
import com.planmeasure.ble.LastDeviceStorage
import com.planmeasure.ble.RememberedDevice
import com.planmeasure.ble.ScanDeviceStore
import com.planmeasure.ble.ScanItem
import com.planmeasure.logging.LogExporter
import com.planmeasure.logging.LogKind
import com.planmeasure.logging.PacketLog
import com.planmeasure.logging.ReportRawDataPolicy
import com.planmeasure.logging.ResearchLogSnapshot
import com.planmeasure.logging.ResearchReportData
import com.planmeasure.research.ObservationText
import com.planmeasure.research.ResearchExperiment
import com.planmeasure.research.ResearchMode
import com.planmeasure.research.ResearchResult
import com.planmeasure.research.ResearchScenarios
import com.planmeasure.research.ResearchStepAnswer
import com.planmeasure.research.ResearchStepKind
import com.planmeasure.research.ResearchStepStatus
import com.planmeasure.research.toReportLine
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class LabScreen {
    Scan,
    Experiment,
    Result,
}

class LabViewModel(app: Application) : AndroidViewModel(app) {

    private val appContext: Application = app

    private val packetLog = PacketLog()
    private val scanner = BleScanner(app)
    private val scanDevices = ScanDeviceStore()
    private val client = BleGattClient(app, packetLog)
    private val lastDeviceStorage = LastDeviceStorage(app)

    val entries = packetLog.entries
    val droppedEntries = packetLog.droppedEntries
    val gattState = client.state

    /** Decoded measurements from the selected protocol; the measurement screens decide what to save. */
    val deviceFrames = client.frames

    /** Protocol chosen for the current connection, or `null` for an unknown device. */
    val selectedProtocol = client.selectedProtocol

    private val _screen = MutableStateFlow(LabScreen.Scan)
    val screen = _screen.asStateFlow()

    /** Open experiment, or `null` when the lab is only scanning. */
    private val _experiment = MutableStateFlow<ResearchExperiment?>(null)
    val experiment = _experiment.asStateFlow()

    /** Finished report waiting to be saved or shared. */
    private val _result = MutableStateFlow<ResearchResult?>(null)
    val result = _result.asStateFlow()

    private val _devices = MutableStateFlow<List<ScanItem>>(emptyList())
    val devices = _devices.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning = _scanning.asStateFlow()

    private val _connectingAddress = MutableStateFlow<String?>(null)
    val connectingAddress = _connectingAddress.asStateFlow()

    private val _requestMtuOnConnect = MutableStateFlow(true)
    val requestMtuOnConnect = _requestMtuOnConnect.asStateFlow()

    /** The device that will be restored when the connection is lost or the app restarts. */
    private val _lastDevice = MutableStateFlow(
        lastDeviceStorage.load()?.takeIf { it.protocolConfirmed },
    )
    val lastDevice = _lastDevice.asStateFlow()

    /** True while the app is trying to reconnect to [lastDevice] without user interaction. */
    private val _reconnecting = MutableStateFlow(false)
    val reconnecting = _reconnecting.asStateFlow()

    private val _snackbar = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbar = _snackbar.asSharedFlow()

    private var scanJob: Job? = null
    private var scanGeneration = 0L
    private var reconnectJob: Job? = null
    private var experimentJob: Job? = null

    /** Address of the device of the open experiment; kept out of the report. */
    private var experimentAddress: String? = null
    private var finishing = false

    /** Name from the scan result, used when the connected device reports no local name. */
    private var activeDeviceName: String? = null

    /** Set by [disconnect]: a lost link is expected then and must not be restored. */
    private var explicitDisconnect = false

    /** True while [openSession] owns the GATT client, so its internal cleanup is not a link loss. */
    private var sessionInProgress = false

    private val sessionMutex = Mutex()

    init {
        deleteLegacyLogs()
        observeConnection()
        observeProtocolConfirmation()
        restoreLastDevice()
    }

    /**
     * Removes the always-on log files written by releases before ADR 0052.
     *
     * Those files could contain MAC addresses of nearby devices and had no size limit, so
     * leaving them on the device after an update would defeat the new privacy rule.
     */
    private fun deleteLegacyLogs() {
        val directories = listOfNotNull(
            appContext.getExternalFilesDir(null),
            appContext.filesDir,
        ).distinct()
        for (directory in directories) {
            for (name in LEGACY_LOG_FILES) {
                val _ = runCatching { File(directory, name).delete() }
            }
        }
    }

    val adapter: BluetoothAdapter? get() = scanner.adapter

    private fun tr(@StringRes id: Int, vararg args: Any): String =
        appContext.getString(id, *args)

    private fun trPlural(@PluralsRes id: Int, count: Int): String =
        appContext.resources.getQuantityString(id, count, count)

    /**
     * Watches the link state to notice a connection lost without an explicit disconnect.
     *
     * [BleGattClient.state] resets to an empty [GattState] both on a real loss and when the
     * client closes a connection on purpose, hence the [explicitDisconnect] and
     * [sessionInProgress] guards.
     */
    private fun observeConnection() {
        viewModelScope.launch {
            var wasConnected = false
            var connectedAddress: String? = null
            client.state.collect { state ->
                if (state.connected && state.deviceAddress != null) {
                    connectedAddress = state.deviceAddress
                }
                if (wasConnected && !state.connected && !explicitDisconnect && !sessionInProgress) {
                    val address = connectedAddress
                    connectedAddress = null
                    if (_experiment.value != null) {
                        packetLog.add(
                            LogKind.SYSTEM,
                            "CONNECT",
                            "Connection lost during experiment",
                        )
                    } else {
                        onConnectionLost(address)
                    }
                }
                if (!state.connected) connectedAddress = null
                wasConnected = state.connected
            }
        }
    }

    /**
     * Restores only the confirmed measurement device. A link lost while connected to some other
     * device is not redirected to the rangefinder behind the user's back.
     */
    private fun onConnectionLost(address: String?) {
        val device = _lastDevice.value
        if (device != null && address == device.address) {
            packetLog.add(LogKind.SYSTEM, "CONNECT", "Connection lost, restoring")
            startReconnect(device)
        } else {
            packetLog.add(LogKind.SYSTEM, "CONNECT", "Connection lost")
        }
    }

    /**
     * Stores a device as the measurement one only after its protocol produced a real frame.
     *
     * Experiments never update it: the lab session serves research and must not move the
     * measurement connection to the device that happened to be investigated (ADR 0052, 0053).
     */
    private fun observeProtocolConfirmation() {
        viewModelScope.launch {
            client.selectedProtocol.collect { protocol ->
                if (protocol?.confirmed != true) return@collect
                if (_experiment.value != null) return@collect
                if (_screen.value != LabScreen.Scan) return@collect
                val state = client.state.value
                val address = state.deviceAddress ?: return@collect
                val remembered = RememberedDevice(
                    address = address,
                    name = state.deviceName ?: activeDeviceName,
                    protocolId = protocol.id,
                    protocolConfirmed = true,
                )
                lastDeviceStorage.save(remembered)
                _lastDevice.value = remembered
            }
        }
    }

    private fun restoreLastDevice() {
        val device = _lastDevice.value?.takeIf { it.protocolConfirmed } ?: return
        packetLog.add(LogKind.SYSTEM, "CONNECT", "Restoring last device")
        startReconnect(device, firstDelayMs = 0L)
    }

    /**
     * Retries [device] with a growing delay until it connects or the attempts are cancelled.
     *
     * Attempts are not time-limited: the phone can stay out of range for a while, and the
     * user can cancel them from the connection screen.
     */
    private fun startReconnect(
        device: RememberedDevice,
        firstDelayMs: Long = FIRST_RECONNECT_DELAY_MS,
    ) {
        if (reconnectJob?.isActive == true) return
        _reconnecting.value = true
        reconnectJob = viewModelScope.launch {
            var attempt = 0
            var firstIteration = true
            var waitingLogged = false
            while (isActive) {
                delay(if (firstIteration) firstDelayMs else reconnectDelayMs(attempt))
                firstIteration = false
                if (!canUseBluetooth()) {
                    // Permissions can be revoked and Bluetooth can be turned off at any
                    // moment; keep waiting instead of giving the restoration up.
                    if (!waitingLogged) {
                        packetLog.add(
                            LogKind.SYSTEM,
                            "CONNECT",
                            "Auto-reconnect is on hold: Bluetooth is off or permissions are missing",
                        )
                        waitingLogged = true
                    }
                    continue
                }
                waitingLogged = false
                attempt++
                packetLog.add(
                    LogKind.SYSTEM,
                    "CONNECT",
                    "Reconnect attempt $attempt",
                )
                val restored = openSession(
                    address = device.address,
                    name = device.name,
                    requestMtu = true,
                    notifyErrors = false,
                    subscribeAllCharacteristics = false,
                )
                if (restored) {
                    packetLog.add(
                        LogKind.GATT,
                        "CONNECT",
                        "Connection restored",
                    )
                    _reconnecting.value = false
                    return@launch
                }
            }
        }
    }

    private fun reconnectDelayMs(attempt: Int): Long =
        RECONNECT_DELAYS_MS[(attempt - 1).coerceIn(0, RECONNECT_DELAYS_MS.lastIndex)]

    private fun canUseBluetooth(): Boolean =
        BlePermissions.hasAll(appContext) && BleUtils.isBluetoothEnabled(appContext)

    fun startScan() {
        if (_scanning.value) return
        val generation = ++scanGeneration
        val previous = scanJob
        scanDevices.clear()
        _devices.value = emptyList()
        _scanning.value = true
        scanJob = viewModelScope.launch {
            // Let the previous callbackFlow finish stopScan before starting a new scan.
            previous?.cancelAndJoin()
            if (generation != scanGeneration) return@launch

            // Results arrive many times per second, so they are published in batches: a list
            // that only changes once in a while stays readable while the user scrolls it.
            val publisher = launch {
                while (isActive) {
                    delay(SCAN_PUBLISH_INTERVAL_MS)
                    if (generation == scanGeneration) publishScanSnapshot()
                }
            }
            try {
                scanner.scan()
                    .catch { _ ->
                        if (generation == scanGeneration) {
                            publishScanSnapshot()
                            _scanning.value = false
                        }
                    }
                    .collect { item ->
                        // Scanning happens before an experiment starts, so nearby devices
                        // never reach the report (ADR 0052).
                        if (generation == scanGeneration) {
                            scanDevices.put(item, scanClockMs())
                        }
                    }
            } finally {
                // The publisher never touches a newer scan: stopScan publishes the final
                // snapshot after invalidating this generation.
                publisher.cancel()
            }
        }
    }

    private fun publishScanSnapshot() {
        scanDevices.pruneStale(scanClockMs())
        _devices.value = scanDevices.items()
    }

    fun stopScan() {
        scanGeneration++
        scanJob?.cancel()
        scanJob = null
        _scanning.value = false
        publishScanSnapshot()
    }

    /**
     * Drops discovered devices not seen for the scan TTL without restarting the scan.
     *
     * Called when the app returns to the foreground, so BLE Lab does not show devices found
     * before a long background pause when it waits for the user to start a new scan.
     */
    fun pruneStaleScanDevices() {
        publishScanSnapshot()
    }

    private fun scanClockMs(): Long = SystemClock.elapsedRealtime()

    fun setRequestMtuOnConnect(enabled: Boolean) {
        _requestMtuOnConnect.value = enabled
    }

    fun connect(item: ScanItem) {
        stopScan()
        cancelReconnect()
        viewModelScope.launch {
            _connectingAddress.value = item.address
            try {
                openSession(
                    address = item.address,
                    name = item.name,
                    requestMtu = _requestMtuOnConnect.value,
                    notifyErrors = true,
                    subscribeAllCharacteristics = false,
                )
            } finally {
                _connectingAddress.value = null
            }
        }
    }

    /**
     * Connects to [address] and subscribes according to the session type.
     *
     * Runs under [sessionMutex] because a manual connect and a restore attempt must never
     * drive the GATT client at the same time.
     */
    private suspend fun openSession(
        address: String,
        name: String?,
        requestMtu: Boolean,
        notifyErrors: Boolean,
        subscribeAllCharacteristics: Boolean,
    ): Boolean = sessionMutex.withLock {
        sessionInProgress = true
        try {
            val device = try {
                adapter?.getRemoteDevice(address)
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: SecurityException) {
                null
            }
            if (device == null) {
                packetLog.add(LogKind.ERROR, "CONNECT", "Invalid device address")
                if (notifyErrors) _snackbar.tryEmit(tr(R.string.error_invalid_address))
                return@withLock false
            }

            if (!client.connect(device, fallbackName = name)) {
                if (notifyErrors) _snackbar.tryEmit(tr(R.string.error_connection_failed))
                return@withLock false
            }
            activeDeviceName = client.state.value.deviceName ?: name
            if (requestMtu) client.requestMtu(517)
            if (!client.discoverServices()) {
                if (notifyErrors) _snackbar.tryEmit(tr(R.string.error_discovery_failed))
                return@withLock false
            }
            client.resolveDeviceName()
            activeDeviceName = client.state.value.deviceName ?: activeDeviceName ?: name
            val resolvedName = client.state.value.deviceName
            if (resolvedName != null) {
                val experiment = _experiment.value
                if (experiment != null && experiment.deviceName.isNullOrBlank()) {
                    _experiment.value = experiment.copy(deviceName = resolvedName)
                }
                if (experiment == null) updateRememberedDeviceName(resolvedName)
            }
            client.resolveMeasurementProtocol()
            if (subscribeAllCharacteristics) {
                client.subscribeAll()
            } else {
                client.subscribeMeasurementCharacteristics()
            }

            explicitDisconnect = false
            true
        } finally {
            sessionInProgress = false
        }
    }

    private fun updateRememberedDeviceName(name: String) {
        val remembered = _lastDevice.value ?: return
        val address = client.state.value.deviceAddress ?: return
        if (remembered.address != address || remembered.name == name) return
        val updated = remembered.copy(name = name)
        lastDeviceStorage.save(updated)
        _lastDevice.value = updated
    }

    fun disconnect() {
        explicitDisconnect = true
        cancelReconnect()
        client.disconnect()
        _screen.value = LabScreen.Scan
    }

    /**
     * Forgets the remembered measurement device and drops its link without touching saved data.
     *
     * Stops automatic restore attempts and disconnects only when the active link belongs to the
     * remembered device. An experiment is never interrupted by forgetting the measurement device.
     */
    fun forgetDevice() {
        val remembered = _lastDevice.value ?: return
        if (_experiment.value != null) return
        val wasReconnecting = _reconnecting.value
        val connectedAddress = gattState.value.deviceAddress
        lastDeviceStorage.clear()
        _lastDevice.value = null
        cancelReconnect()
        if (wasReconnecting || connectedAddress == remembered.address) {
            explicitDisconnect = true
            client.disconnect()
        }
        _snackbar.tryEmit(tr(R.string.connect_device_forgotten))
    }

    /**
     * Starts an explicit research experiment with a fresh connection.
     *
     * The previous link is closed before recording starts, so the report contains the whole
     * handshake of this device and nothing from the normal measurement session (ADR 0052).
     */
    fun startExperiment(item: ScanItem, mode: ResearchMode, scenarioId: String?) {
        beginExperiment(
            address = item.address,
            deviceName = item.name,
            mode = mode,
            scenarioId = scenarioId,
        )
    }

    /**
     * Starts an experiment with the already connected device after reconnecting to it from scratch.
     *
     * A connected peripheral usually stops advertising and is absent from scan results, but the
     * report still needs a fresh connection and full handshake (ADR 0052).
     */
    fun startExperimentWithConnectedDevice(mode: ResearchMode, scenarioId: String?) {
        val state = gattState.value
        if (!state.connected) return
        val address = state.deviceAddress ?: return
        beginExperiment(
            address = address,
            deviceName = state.deviceName ?: activeDeviceName,
            mode = mode,
            scenarioId = scenarioId,
        )
    }

    private fun beginExperiment(
        address: String,
        deviceName: String?,
        mode: ResearchMode,
        scenarioId: String?,
    ) {
        if (_experiment.value != null) return
        val scenario = if (mode == ResearchMode.Scenario) {
            ResearchScenarios.byId(scenarioId) ?: return
        } else {
            null
        }

        stopScan()
        cancelReconnect()
        experimentJob?.cancel()
        experimentJob = null
        explicitDisconnect = true
        client.disconnect()

        val startedAt = System.currentTimeMillis()
        packetLog.startSession(startedAt)
        packetLog.add(
            LogKind.SYSTEM,
            "SESSION",
            "Experiment started; mode=${mode.reportName}; scenario=${scenario?.id ?: "none"}",
        )

        _result.value = null
        _experiment.value = ResearchExperiment(
            mode = mode,
            scenario = scenario,
            deviceName = deviceName,
            startedAt = startedAt,
        )
        experimentAddress = address
        _screen.value = LabScreen.Experiment

        experimentJob = viewModelScope.launch {
            _connectingAddress.value = address
            try {
                openSession(
                    address = address,
                    name = deviceName,
                    requestMtu = _requestMtuOnConnect.value,
                    notifyErrors = true,
                    subscribeAllCharacteristics = true,
                )
            } finally {
                _connectingAddress.value = null
            }
        }
    }

    /** Retries the connection of the open experiment without starting a new session. */
    fun retryExperimentConnection() {
        val experiment = _experiment.value ?: return
        val address = experimentAddress ?: return
        if (_connectingAddress.value != null) return
        cancelReconnect()
        experimentJob?.cancel()
        experimentJob = viewModelScope.launch {
            _connectingAddress.value = address
            try {
                openSession(
                    address = address,
                    name = experiment.deviceName,
                    requestMtu = _requestMtuOnConnect.value,
                    notifyErrors = true,
                    subscribeAllCharacteristics = true,
                )
            } finally {
                _connectingAddress.value = null
            }
        }
    }

    fun completeScenarioStep() {
        val experiment = _experiment.value ?: return
        val step = experiment.currentStep ?: return
        if (step.kind == ResearchStepKind.OBSERVATION) return
        packetLog.marker("Step ${step.id}: done")
        advanceScenario(
            experiment,
            ResearchStepAnswer(stepId = step.id, status = ResearchStepStatus.CONFIRMED),
        )
    }

    fun observeScenarioStep(value: String?, unit: String?, comment: String?) {
        val experiment = _experiment.value ?: return
        val step = experiment.currentStep ?: return
        if (step.kind != ResearchStepKind.OBSERVATION) return
        packetLog.marker("Step ${step.id}: ${ObservationText.format(value, unit, comment)}")
        advanceScenario(
            experiment,
            ResearchStepAnswer(
                stepId = step.id,
                status = ResearchStepStatus.OBSERVED,
                value = value?.trim()?.ifBlank { null },
                unit = unit?.trim()?.ifBlank { null },
                comment = comment?.trim()?.ifBlank { null },
            ),
        )
    }

    fun skipScenarioStep() {
        val experiment = _experiment.value ?: return
        val step = experiment.currentStep ?: return
        packetLog.marker("Step ${step.id}: skipped")
        advanceScenario(
            experiment,
            ResearchStepAnswer(stepId = step.id, status = ResearchStepStatus.SKIPPED),
        )
    }

    private fun advanceScenario(experiment: ResearchExperiment, answer: ResearchStepAnswer) {
        _experiment.value = experiment.copy(
            stepIndex = experiment.stepIndex + 1,
            stepAnswers = experiment.stepAnswers + answer,
        )
    }

    /** Adds a free-form observation to the running experiment. */
    fun addMarker(value: String?, unit: String?, comment: String?) {
        if (_experiment.value == null) return
        packetLog.marker("Marker: ${ObservationText.format(value, unit, comment)}")
    }

    /** Finishes the experiment, stops recording and opens the shareable report. */
    fun finishExperiment() {
        val experiment = _experiment.value ?: return
        if (finishing) return
        finishing = true
        try {
            experimentJob?.cancel()
            experimentJob = null
            _connectingAddress.value = null

            val snapshot = packetLog.finishSession()
            val state = gattState.value
            val completed = experiment.scenarioCompleted
            val report = buildReport(experiment, snapshot, state, completed)

            _result.value = ResearchResult(
                fileName = researchFileName(snapshot.endedAt),
                report = report,
                entries = snapshot.entries.size,
                droppedEntries = snapshot.droppedEntries,
                durationMs = snapshot.endedAt - snapshot.startedAt,
                mode = experiment.mode,
                scenarioId = experiment.scenario?.id,
                hasRawTraffic = ReportRawDataPolicy.hasRetainedRawTraffic(snapshot.entries),
            )
            _experiment.value = null
            experimentAddress = null
            _screen.value = LabScreen.Result

            explicitDisconnect = true
            cancelReconnect()
            client.disconnect()
        } finally {
            finishing = false
        }
    }

    /** Leaves the experiment without saving anything. */
    fun cancelExperiment() {
        if (_experiment.value == null) return
        experimentJob?.cancel()
        experimentJob = null
        _connectingAddress.value = null
        packetLog.discardSession()
        _experiment.value = null
        experimentAddress = null
        explicitDisconnect = true
        cancelReconnect()
        client.disconnect()
        _screen.value = LabScreen.Scan
    }

    fun dismissResult() {
        _result.value = null
        packetLog.discardSession()
        _screen.value = LabScreen.Scan
    }

    fun markResultSaved() {
        _result.value = _result.value?.copy(saved = true)
    }

    fun markResultShared() {
        _result.value = _result.value?.copy(shared = true)
    }

    /** Stops automatic restore attempts; the remembered device itself is kept. */
    fun cancelReconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
        _reconnecting.value = false
    }

    fun setNotifications(chUuid: UUID, enabled: Boolean) {
        viewModelScope.launch {
            if (!client.setNotifications(chUuid, enabled)) {
                _snackbar.tryEmit(tr(R.string.error_notifications))
            }
        }
    }

    fun read(chUuid: UUID) {
        viewModelScope.launch {
            if (client.readCharacteristic(chUuid) == null) {
                _snackbar.tryEmit(tr(R.string.error_read_failed))
            }
        }
    }

    fun readAll() {
        viewModelScope.launch {
            val count = client.readAllReadable()
            _snackbar.tryEmit(trPlural(R.plurals.msg_read_count, count))
        }
    }

    fun subscribeAll() {
        viewModelScope.launch {
            val count = client.subscribeAll()
            _snackbar.tryEmit(trPlural(R.plurals.msg_subscribed_count, count))
        }
    }

    fun write(chUuid: UUID, value: ByteArray, withResponse: Boolean) {
        viewModelScope.launch {
            if (!client.writeCharacteristic(chUuid, value, withResponse)) {
                _snackbar.tryEmit(tr(R.string.error_write_failed))
            }
        }
    }

    private fun buildReport(
        experiment: ResearchExperiment,
        snapshot: ResearchLogSnapshot,
        state: GattState,
        completed: Boolean,
    ): String {
        val steps = buildList {
            experiment.stepAnswers.forEach { add(it.toReportLine()) }
            if (!completed) {
                experiment.currentStep?.let {
                    add(
                        ResearchStepAnswer(
                            stepId = it.id,
                            status = ResearchStepStatus.ABORTED,
                        ).toReportLine(),
                    )
                }
            }
        }
        return LogExporter.toResearchReport(
            ResearchReportData(
                metadata = reportMetadata(experiment, snapshot, state, completed),
                gattDump = buildGattDump(state),
                steps = steps,
                entries = snapshot.entries,
                droppedEntries = snapshot.droppedEntries,
            ),
        )
    }

    private fun reportMetadata(
        experiment: ResearchExperiment,
        snapshot: ResearchLogSnapshot,
        state: GattState,
        completed: Boolean,
    ): List<Pair<String, String>> {
        val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val device = state.deviceName ?: experiment.deviceName ?: "unknown"
        val phone = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        return buildList {
            add("format_version" to "1")
            add("tool" to "Plan & Measure BLE Lab")
            add("app" to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            add("started_at" to timeFormat.format(Date(snapshot.startedAt)))
            add("ended_at" to timeFormat.format(Date(snapshot.endedAt)))
            add("duration_ms" to (snapshot.endedAt - snapshot.startedAt).toString())
            add("mode" to experiment.mode.reportName)
            add("scenario" to (experiment.scenario?.id ?: "none"))
            val protocol = client.selectedProtocol.value
            add("protocol" to (protocol?.id ?: "unknown"))
            add("protocol_confirmed" to (protocol?.confirmed == true).toString())
            if (experiment.scenario != null) {
                add("scenario_completed" to completed.toString())
            }
            add("device" to device)
            add("mtu" to state.mtu.toString())
            add("android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            add("phone" to phone.ifEmpty { "unknown" })
            add("records" to snapshot.entries.size.toString())
            add("total_entries" to (snapshot.entries.size + snapshot.droppedEntries).toString())
            add("truncated" to (snapshot.droppedEntries > 0).toString())
            add("dropped_entries" to snapshot.droppedEntries.toString())
            snapshot.entries.firstOrNull()?.let { add("first_seq" to it.seq.toString()) }
        }
    }

    /** GATT tree as plain lines; the report prefixes every line with `#` (ADR 0052). */
    private fun buildGattDump(state: GattState): String = buildString {
        for (service in state.services) {
            appendLine("service ${service.uuid}  (${BleUuids.label(service.uuid)})")
            for (characteristic in service.characteristics) {
                appendLine(
                    "  char ${characteristic.uuid}  [${characteristic.propertiesLabel}]" +
                        "  (${BleUuids.label(characteristic.uuid)})",
                )
                if (characteristic.descriptorUuids.isNotEmpty()) {
                    appendLine(
                        "       descriptors: " +
                            characteristic.descriptorUuids.joinToString(", ") { BleUuids.label(it) },
                    )
                }
            }
        }
    }

    private fun researchFileName(endedAt: Long): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(endedAt))
        return "ble-session-$stamp.txt"
    }

    override fun onCleared() {
        stopScan()
        cancelReconnect()
        experimentJob?.cancel()
        packetLog.discardSession()
        client.disconnect()
        super.onCleared()
    }

    private companion object {
        val LEGACY_LOG_FILES = listOf("ble-log.txt", "gatt.txt")
        const val SCAN_PUBLISH_INTERVAL_MS = 2_000L
        const val FIRST_RECONNECT_DELAY_MS = 2_000L
        val RECONNECT_DELAYS_MS = longArrayOf(2_000L, 4_000L, 8_000L, 15_000L, 30_000L)
    }
}
