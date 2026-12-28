package com.biketrackd.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import com.biketrackd.app.cycling.CyclingPreferences
import com.biketrackd.app.cycling.DrivetrainConfig
import com.biketrackd.app.cycling.GearSampleInput
import com.biketrackd.app.cycling.GearShiftTracker
import com.biketrackd.app.cycling.GearTrackerSnapshot
import com.biketrackd.app.cycling.SIMULATED_GEARED_RIDE_STEPS
import com.biketrackd.app.cycling.wheelRpmFromSpeedKmh
import com.biketrackd.app.location.LocationState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DiscoveredBleDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    val isCyclami: Boolean,
    val isCscSensor: Boolean,
    val inferredMode: CscSensorMode,
    val manufacturerHex: String?,
    val manufacturerMac: String?,
)

data class ConnectedSensorDetails(
    val address: String,
    val name: String,
    val manufacturer: String? = null,
    val model: String? = null,
    val firmware: String? = null,
    val software: String? = null,
    val batteryPercent: Int? = null,
    val sensorLocation: String? = null,
    val cscFeature: CscFeatureInfo? = null,
    val hasVendorService: Boolean = false,
)

data class DiagnosticFrame(
    val id: Int,
    val time: String,
    val hex: String,
    val summary: String,
)

enum class BleConnectionStatus { DISCONNECTED, CONNECTING, CONNECTED }

/**
 * Native Android BLE client for CYCLAMI C1 (C1-A / V5.02) and standard CSC (0x1816) sensors,
 * fused with BikeTrackd's GPS LocationState to calculate Wheel RPM and gear shifts.
 */
@SuppressLint("MissingPermission")
object CyclamiBleManager {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private var appContext: Context? = null
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var scanner: BluetoothLeScanner? = null
    private var activeGatt: BluetoothGatt? = null
    private var currentBikeId: Long? = null

    private val cscTracker = CscTelemetryTracker()
    private val gearTracker = GearShiftTracker()

    private var lastLocationState: LocationState = LocationState()
    private var isSessionActive = false
    private var frameCounter = 0

    // Sequential GATT operation queue (Android drops concurrent reads/descriptor writes)
    private val gattOpQueue = ArrayDeque<() -> Unit>()
    private var gattOpInFlight = false

    private val scanRunnables = mutableListOf<Runnable>()
    private var demoRunnables = mutableListOf<Runnable>()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _connectionStatus = MutableStateFlow(BleConnectionStatus.DISCONNECTED)
    val connectionStatus: StateFlow<BleConnectionStatus> = _connectionStatus.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<DiscoveredBleDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<DiscoveredBleDevice>> = _discoveredDevices.asStateFlow()
    private val devicesMap = LinkedHashMap<String, DiscoveredBleDevice>()

    private val _connectedDetails = MutableStateFlow<ConnectedSensorDetails?>(null)
    val connectedDetails: StateFlow<ConnectedSensorDetails?> = _connectedDetails.asStateFlow()

    private val _cscState = MutableStateFlow(CscTelemetrySnapshot())
    val cscState: StateFlow<CscTelemetrySnapshot> = _cscState.asStateFlow()

    private val _gearState = MutableStateFlow(GearTrackerSnapshot())
    val gearState: StateFlow<GearTrackerSnapshot> = _gearState.asStateFlow()

    private val _wheelCircumferenceMm = MutableStateFlow(2136)
    val wheelCircumferenceMm: StateFlow<Int> = _wheelCircumferenceMm.asStateFlow()

    private val _drivetrain = MutableStateFlow(com.biketrackd.app.cycling.DRIVETRAIN_PRESETS.first())
    val drivetrain: StateFlow<DrivetrainConfig> = _drivetrain.asStateFlow()

    private val _gpsWheelRpm = MutableStateFlow(0f)
    val gpsWheelRpm: StateFlow<Float> = _gpsWheelRpm.asStateFlow()

    private val _rawFrames = MutableStateFlow<List<DiagnosticFrame>>(emptyList())
    val rawFrames: StateFlow<List<DiagnosticFrame>> = _rawFrames.asStateFlow()

    private val _eventLog = MutableStateFlow<List<String>>(emptyList())
    val eventLog: StateFlow<List<String>> = _eventLog.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _demoLabel = MutableStateFlow<String?>(null)
    val demoLabel: StateFlow<String?> = _demoLabel.asStateFlow()

    private val _isReplayActive = MutableStateFlow(false)
    val isReplayActive: StateFlow<Boolean> = _isReplayActive.asStateFlow()

    private val _isGearedDemoActive = MutableStateFlow(false)
    val isGearedDemoActive: StateFlow<Boolean> = _isGearedDemoActive.asStateFlow()

    private val _lastManufacturerHex = MutableStateFlow<String?>(null)
    val lastManufacturerHex: StateFlow<String?> = _lastManufacturerHex.asStateFlow()

    private val _lastManufacturerMac = MutableStateFlow<String?>(null)
    val lastManufacturerMac: StateFlow<String?> = _lastManufacturerMac.asStateFlow()

    private var demoSpeedKmh: Float = 0f
    private var demoDistanceKm: Float = 0f
    private var demoElapsedMs: Long = 0L

    private val tickerRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (_connectionStatus.value == BleConnectionStatus.CONNECTED || _isReplayActive.value) {
                _cscState.value = cscTracker.tick(now)
            }
            if (!_isGearedDemoActive.value) {
                val loc = lastLocationState
                _gpsWheelRpm.value = if (loc.hasFix) {
                    wheelRpmFromSpeedKmh(loc.speedKmh, _wheelCircumferenceMm.value)
                } else {
                    0f
                }
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    fun init(context: Context, bikeId: Long? = null) {
        val app = context.applicationContext
        if (appContext == null) {
            appContext = app
            val bm = app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bluetoothAdapter = bm?.adapter
            mainHandler.postDelayed(tickerRunnable, 1000L)
        }
        val circ = CyclingPreferences.getWheelCircumferenceMm(app)
        val stale = CyclingPreferences.getStaleZeroSeconds(app)
        _wheelCircumferenceMm.value = circ
        cscTracker.updateOptions(circ, stale)
        setActiveBike(bikeId)
    }

    fun setActiveBike(bikeId: Long?) {
        currentBikeId = bikeId
        val ctx = appContext ?: return
        val dt = CyclingPreferences.getDrivetrain(ctx, bikeId)
        _drivetrain.value = dt
        gearTracker.updateConfig(dt, _wheelCircumferenceMm.value)
        _gearState.value = gearTracker.snapshot()
    }

    fun updateWheelCircumference(mm: Int) {
        val clamped = mm.coerceIn(300, 3500)
        _wheelCircumferenceMm.value = clamped
        appContext?.let { CyclingPreferences.setWheelCircumferenceMm(it, clamped) }
        cscTracker.updateOptions(wheelCircumferenceMm = clamped)
        gearTracker.updateConfig(_drivetrain.value, clamped)
        _gearState.value = gearTracker.snapshot()
        log("Wheel circumference set to ${clamped} mm.")
    }

    fun updateDrivetrain(config: DrivetrainConfig) {
        val norm = com.biketrackd.app.cycling.normalizeDrivetrain(config)
        _drivetrain.value = norm
        appContext?.let { CyclingPreferences.setDrivetrain(it, currentBikeId, norm) }
        gearTracker.updateConfig(norm, _wheelCircumferenceMm.value)
        _gearState.value = gearTracker.snapshot()
        log("Drivetrain set: ${norm.name}")
    }

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    fun onLocationUpdate(state: LocationState) {
        lastLocationState = state
        if (state.isSessionActive && !isSessionActive) {
            resetRideMetrics()
        }
        isSessionActive = state.isSessionActive

        if (!_isGearedDemoActive.value) {
            val whlRpm = if (state.hasFix) {
                wheelRpmFromSpeedKmh(state.speedKmh, _wheelCircumferenceMm.value)
            } else {
                0f
            }
            _gpsWheelRpm.value = whlRpm
            feedGearEstimator(System.currentTimeMillis())
        }
    }

    fun resetRideMetrics() {
        _cscState.value = cscTracker.resetRide()
        _gearState.value = gearTracker.resetRide()
        log("Gear shifts & CSC ride metrics reset.")
    }

    private fun feedGearEstimator(timestampMs: Long) {
        val csc = _cscState.value
        val hasSensorWheel = csc.mode == CscSensorMode.SPEED || csc.mode == CscSensorMode.DUAL
        val useDemo = _isGearedDemoActive.value

        val wheelRpm = when {
            useDemo -> wheelRpmFromSpeedKmh(demoSpeedKmh, _wheelCircumferenceMm.value)
            hasSensorWheel -> csc.wheelRpm
            else -> _gpsWheelRpm.value
        }
        val speedKmh = when {
            useDemo -> demoSpeedKmh
            hasSensorWheel -> csc.speedKmh
            lastLocationState.hasFix -> lastLocationState.speedKmh
            else -> 0f
        }
        val elapsedMs = when {
            useDemo -> demoElapsedMs
            lastLocationState.isSessionActive -> lastLocationState.elapsedSeconds * 1000L
            else -> csc.elapsedMs
        }
        val distanceKm = when {
            useDemo -> demoDistanceKm
            hasSensorWheel -> csc.tripDistanceKm
            else -> lastLocationState.totalDistanceMeters / 1000f
        }

        _gearState.value = gearTracker.update(
            GearSampleInput(
                wheelRpm = wheelRpm,
                crankRpm = csc.cadenceRpm,
                speedKmh = speedKmh,
                timestampMs = timestampMs,
                rideElapsedMs = elapsedMs,
                distanceKm = distanceKm,
                isRecording = useDemo || lastLocationState.isSessionActive || csc.packetCount > 0,
            )
        )
    }

    fun startScan(durationSeconds: Int = 15) {
        _lastError.value = null
        val adapter = bluetoothAdapter
        if (adapter == null) {
            _lastError.value = "Bluetooth is not available on this device."
            return
        }
        if (!adapter.isEnabled) {
            _lastError.value = "Bluetooth is turned OFF. Turn it on and retry."
            return
        }
        val leScanner = adapter.bluetoothLeScanner
        if (leScanner == null) {
            _lastError.value = "BLE scanner unavailable."
            return
        }

        stopScan()
        devicesMap.clear()
        _discoveredDevices.value = emptyList()
        scanner = leScanner

        val settingsBuilder = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            settingsBuilder.setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
        }

        try {
            // Unfiltered scan (null filters) so MeiLanKeJi's non-SIG manufacturer data never trips ScanFilter
            leScanner.startScan(null, settingsBuilder.build(), scanCallback)
            _isScanning.value = true
            log("Started unfiltered ${durationSeconds}s LOW_LATENCY BLE scan.")
            val stopTask = Runnable { stopScan() }
            scanRunnables.add(stopTask)
            mainHandler.postDelayed(stopTask, durationSeconds * 1000L)
        } catch (e: Exception) {
            _isScanning.value = false
            _lastError.value = "Scan failed: ${e.message}"
            log("Scan failed: ${e.message}")
        }
    }

    fun stopScan() {
        scanRunnables.forEach { mainHandler.removeCallbacks(it) }
        scanRunnables.clear()
        if (_isScanning.value) {
            try {
                scanner?.stopScan(scanCallback)
            } catch (_: Exception) {
            }
            _isScanning.value = false
            log("BLE scan stopped.")
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val record = result.scanRecord
            val rawName = record?.deviceName?.trim()?.takeIf { it.isNotEmpty() }
                ?: device.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: ""
            val upper = rawName.uppercase(Locale.US)
            val displayName = rawName.ifEmpty { "Unnamed BLE Device" }

            val serviceUuids = record?.serviceUuids ?: emptyList<ParcelUuid>()
            val isCsc = serviceUuids.any { it.uuid == BleUuids.CSC_SERVICE }
            val isCyclami = upper.contains("CYCLAMI") || upper.contains("MEILAN") || Regex("\\bC1\\b").containsMatchIn(upper)
            val inferredMode = when {
                upper.contains("SPD") || upper.contains("SPEED") -> CscSensorMode.SPEED
                upper.contains("CAD") || upper.contains("CADENCE") -> CscSensorMode.CADENCE
                else -> CscSensorMode.UNKNOWN
            }

            var mfgHex: String? = null
            var mfgMac: String? = null
            val mfgData = record?.manufacturerSpecificData
            if (mfgData != null && mfgData.size() > 0) {
                val companyId = mfgData.keyAt(0)
                val payload = mfgData.valueAt(0)
                if (payload != null) {
                    val full = ByteArray(2 + payload.size)
                    full[0] = (companyId and 0xff).toByte()
                    full[1] = ((companyId shr 8) and 0xff).toByte()
                    System.arraycopy(payload, 0, full, 2, payload.size)
                    mfgHex = CscParser.bytesToHex(full)
                    if (isCyclami) {
                        mfgMac = CscParser.decodeCyclamiManufacturerMac(full)
                        _lastManufacturerHex.value = mfgHex
                        _lastManufacturerMac.value = mfgMac
                    }
                }
            }

            val entry = DiscoveredBleDevice(
                address = device.address,
                name = displayName,
                rssi = result.rssi,
                isCyclami = isCyclami,
                isCscSensor = isCsc,
                inferredMode = inferredMode,
                manufacturerHex = mfgHex,
                manufacturerMac = mfgMac,
            )

            mainHandler.post {
                devicesMap[entry.address] = entry
                _discoveredDevices.value = devicesMap.values.sortedByDescending { d ->
                    (if (d.isCyclami) 1000 else 0) +
                        (if (d.isCscSensor) 500 else 0) +
                        (if (d.name != "Unnamed BLE Device") 100 else 0) +
                        d.rssi
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            mainHandler.post {
                _isScanning.value = false
                _lastError.value = "BLE scan error code: $errorCode"
                log("BLE scan failed (code $errorCode).")
            }
        }
    }

    fun connect(deviceInfo: DiscoveredBleDevice) {
        stopDemos()
        stopScan()
        disconnect()
        _lastError.value = null

        val ctx = appContext ?: return
        val adapter = bluetoothAdapter ?: return
        val btDevice: BluetoothDevice = try {
            adapter.getRemoteDevice(deviceInfo.address)
        } catch (e: Exception) {
            _lastError.value = "Invalid MAC: ${deviceInfo.address}"
            return
        }

        _connectionStatus.value = BleConnectionStatus.CONNECTING
        _connectedDetails.value = ConnectedSensorDetails(
            address = deviceInfo.address,
            name = deviceInfo.name,
        )
        deviceInfo.manufacturerHex?.let { _lastManufacturerHex.value = it }
        deviceInfo.manufacturerMac?.let { _lastManufacturerMac.value = it }
        log("Connecting to ${deviceInfo.name} (${deviceInfo.address})...")

        activeGatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            btDevice.connectGatt(ctx, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            btDevice.connectGatt(ctx, false, gattCallback)
        }
    }

    fun disconnect() {
        gattOpQueue.clear()
        gattOpInFlight = false
        try {
            activeGatt?.disconnect()
            activeGatt?.close()
        } catch (_: Exception) {
        }
        activeGatt = null
        if (_connectionStatus.value != BleConnectionStatus.DISCONNECTED) {
            _connectionStatus.value = BleConnectionStatus.DISCONNECTED
            log("Disconnected from BLE sensor.")
        }
        _connectedDetails.value = null
    }

    private fun enqueueGattOp(op: () -> Unit) {
        gattOpQueue.addLast(op)
        pumpGattQueue()
    }

    private fun pumpGattQueue() {
        if (gattOpInFlight) return
        val next = gattOpQueue.removeFirstOrNull() ?: return
        gattOpInFlight = true
        mainHandler.post {
            try {
                next()
            } catch (_: Exception) {
                gattOpInFlight = false
                pumpGattQueue()
            }
        }
    }

    private fun completeGattOp() {
        gattOpInFlight = false
        pumpGattQueue()
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            mainHandler.post {
                if (status != BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_DISCONNECTED) {
                    log("GATT disconnected (status=$status).")
                    disconnect()
                    return@post
                }
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        log("GATT connected — discovering services...")
                        gattOpQueue.clear()
                        gattOpInFlight = false
                        gatt.discoverServices()
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        log("Sensor disconnected.")
                        disconnect()
                    }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            mainHandler.post {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    _lastError.value = "Service discovery failed (status=$status)."
                    disconnect()
                    return@post
                }

                val cscSvc = gatt.getService(BleUuids.CSC_SERVICE)
                val cscMeas = cscSvc?.getCharacteristic(BleUuids.CSC_MEASUREMENT)
                if (cscMeas == null) {
                    _lastError.value = "Device does not expose CSC Measurement (0x2A5B)."
                    disconnect()
                    return@post
                }

                val hasVendor = gatt.getService(BleUuids.VENDOR_SERVICE) != null
                val cur = _connectedDetails.value ?: ConnectedSensorDetails(
                    address = gatt.device.address,
                    name = gatt.device.name ?: "CYCLAMI C1",
                )
                _connectedDetails.value = cur.copy(hasVendorService = hasVendor)
                appContext?.let { CyclingPreferences.setLastDevice(it, cur.address, cur.name) }

                cscTracker.resetSession()
                _cscState.value = cscTracker.snapshot()
                _connectionStatus.value = BleConnectionStatus.CONNECTED

                // Queue standard reads sequentially before subscribing
                val devInfo = gatt.getService(BleUuids.DEVICE_INFO_SERVICE)
                listOfNotNull(
                    devInfo?.getCharacteristic(BleUuids.MANUFACTURER_NAME),
                    devInfo?.getCharacteristic(BleUuids.MODEL_NUMBER),
                    devInfo?.getCharacteristic(BleUuids.FIRMWARE_REVISION),
                    devInfo?.getCharacteristic(BleUuids.SOFTWARE_REVISION),
                    gatt.getService(BleUuids.BATTERY_SERVICE)?.getCharacteristic(BleUuids.BATTERY_LEVEL),
                    cscSvc.getCharacteristic(BleUuids.SENSOR_LOCATION),
                    cscSvc.getCharacteristic(BleUuids.CSC_FEATURE),
                ).forEach { char ->
                    enqueueGattOp {
                        if (!gatt.readCharacteristic(char)) completeGattOp()
                    }
                }

                // Subscribe to CSC 0x2A5B notifications
                enqueueGattOp {
                    gatt.setCharacteristicNotification(cscMeas, true)
                    val cccd = cscMeas.getDescriptor(BleUuids.CCCD)
                    if (cccd != null) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val rc = gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                            if (rc != 0) completeGattOp()
                        } else {
                            @Suppress("DEPRECATION")
                            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            @Suppress("DEPRECATION")
                            if (!gatt.writeDescriptor(cccd)) completeGattOp()
                        }
                    } else {
                        completeGattOp()
                    }
                }

                log("Connected & subscribed to CSC 0x2A5B.")
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            mainHandler.post { completeGattOp() }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: ByteArray(0)
            mainHandler.post {
                if (status == BluetoothGatt.GATT_SUCCESS) handleCharacteristicRead(characteristic.uuid, value)
                completeGattOp()
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            mainHandler.post {
                if (status == BluetoothGatt.GATT_SUCCESS) handleCharacteristicRead(characteristic.uuid, value)
                completeGattOp()
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            mainHandler.post { handleCharacteristicChanged(characteristic.uuid, value) }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            mainHandler.post { handleCharacteristicChanged(characteristic.uuid, value) }
        }
    }

    private fun handleCharacteristicRead(uuid: java.util.UUID, value: ByteArray) {
        val cur = _connectedDetails.value ?: return
        _connectedDetails.value = when (uuid) {
            BleUuids.MANUFACTURER_NAME -> cur.copy(manufacturer = CscParser.decodeUtf8(value))
            BleUuids.MODEL_NUMBER -> cur.copy(model = CscParser.decodeUtf8(value))
            BleUuids.FIRMWARE_REVISION -> cur.copy(firmware = CscParser.decodeUtf8(value))
            BleUuids.SOFTWARE_REVISION -> cur.copy(software = CscParser.decodeUtf8(value))
            BleUuids.BATTERY_LEVEL -> cur.copy(batteryPercent = value.firstOrNull()?.let { it.toInt() and 0xff })
            BleUuids.SENSOR_LOCATION -> {
                val id = value.firstOrNull()?.let { it.toInt() and 0xff }
                cur.copy(sensorLocation = id?.let { BleUuids.SENSOR_LOCATIONS[it] ?: "Unknown ($it)" })
            }
            BleUuids.CSC_FEATURE -> cur.copy(cscFeature = CscParser.decodeCscFeature(value))
            else -> cur
        }
    }

    private fun handleCharacteristicChanged(uuid: java.util.UUID, value: ByteArray) {
        val now = System.currentTimeMillis()
        when (uuid) {
            BleUuids.CSC_MEASUREMENT -> {
                val snap = cscTracker.ingest(value, now)
                _cscState.value = snap
                recordFrame(value, snap)
                feedGearEstimator(now)
            }
            BleUuids.BATTERY_LEVEL -> {
                val pct = value.firstOrNull()?.let { it.toInt() and 0xff } ?: return
                _connectedDetails.value = _connectedDetails.value?.copy(batteryPercent = pct)
            }
        }
    }

    fun startRealCaptureReplay() {
        stopDemos()
        disconnect()
        cscTracker.resetSession()
        gearTracker.resetRide()
        _cscState.value = cscTracker.snapshot()
        _gearState.value = gearTracker.snapshot()
        _lastManufacturerHex.value = "38 f0 ec f6 14 d3 5f 02 70 77"
        _lastManufacturerMac.value = "D3:14:F6:EC:F0:38"
        _connectedDetails.value = ConnectedSensorDetails(
            address = "D3:14:F6:EC:F0:38",
            name = "CYCLAMI-SPD (Replay)",
            manufacturer = "MeiLanKeJi",
            model = "C1-A",
            firmware = "V5.02",
            software = "V5.02",
            batteryPercent = 0,
            sensorLocation = "Rear wheel",
            cscFeature = CscFeatureInfo("0x0007", true, true, true),
            hasVendorService = true,
        )
        _isReplayActive.value = true
        log("Replaying 10 real CYCLAMI-SPD frames from 2026-12-28 capture...")

        var totalDelay = 0L
        CscParser.REAL_C1_REPLAY_PACKETS.forEach { pkt ->
            totalDelay += pkt.delayMs
            val r = Runnable {
                val bytes = CscParser.hexToBytes(pkt.hex)
                val snap = cscTracker.ingest(bytes, System.currentTimeMillis())
                _cscState.value = snap
                recordFrame(bytes, snap)
            }
            demoRunnables.add(r)
            mainHandler.postDelayed(r, totalDelay)
        }
        val endR = Runnable {
            _isReplayActive.value = false
            log("Replay finished.")
        }
        demoRunnables.add(endR)
        mainHandler.postDelayed(endR, totalDelay + 4000L)
    }

    fun startGearedRideDemo() {
        stopDemos()
        disconnect()
        cscTracker.resetSession()
        gearTracker.resetRide()
        _cscState.value = cscTracker.snapshot()
        _gearState.value = gearTracker.snapshot()
        demoSpeedKmh = 0f
        demoDistanceKm = 0f
        demoElapsedMs = 0L
        _isGearedDemoActive.value = true
        log("Running 18s simulated geared ride (GPS Wheel RPM + C1 Cadence)...")

        val baseTime = System.currentTimeMillis()
        var cumRevs = 10
        var crankTicks = 1024
        cscTracker.ingest(CscParser.encodeCrankPacket(cumRevs, crankTicks), baseTime)

        SIMULATED_GEARED_RIDE_STEPS.forEachIndexed { idx, step ->
            val delayMs = (idx + 1) * 1000L
            val r = Runnable {
                val ts = baseTime + delayMs
                demoSpeedKmh = step.speedKmh
                demoElapsedMs = delayMs
                demoDistanceKm += (step.speedKmh / 3.6f) / 1000f
                _gpsWheelRpm.value = wheelRpmFromSpeedKmh(step.speedKmh, _wheelCircumferenceMm.value)

                if (step.crankRpm > 0f) {
                    val dTicks = ((60f / step.crankRpm) * 1024f).toInt()
                    cumRevs = (cumRevs + 1) and 0xffff
                    crankTicks = (crankTicks + dTicks) and 0xffff
                }
                val bytes = CscParser.encodeCrankPacket(cumRevs, crankTicks)
                val snap = cscTracker.ingest(bytes, ts)
                _cscState.value = snap
                recordFrame(bytes, snap)
                _demoLabel.value = step.label
                feedGearEstimator(ts)
            }
            demoRunnables.add(r)
            mainHandler.postDelayed(r, delayMs)
        }
        val endR = Runnable {
            _isGearedDemoActive.value = false
            _demoLabel.value = null
            log("Geared ride demo finished — review the shift timeline!")
        }
        demoRunnables.add(endR)
        mainHandler.postDelayed(endR, (SIMULATED_GEARED_RIDE_STEPS.size + 1) * 1000L)
    }

    fun stopDemos() {
        demoRunnables.forEach { mainHandler.removeCallbacks(it) }
        demoRunnables.clear()
        _isReplayActive.value = false
        _isGearedDemoActive.value = false
        _demoLabel.value = null
        demoSpeedKmh = 0f
    }

    private fun recordFrame(bytes: ByteArray, snap: CscTelemetrySnapshot) {
        frameCounter += 1
        val summary = when (snap.mode) {
            CscSensorMode.CADENCE -> "CAD ${snap.cadenceRpm.toInt()} rpm (crank ${snap.totalCrankRevs ?: "—"})"
            CscSensorMode.DUAL -> "DUAL %.1f km/h · %d rpm".format(snap.speedKmh, snap.cadenceRpm.toInt())
            else -> "SPD %.1f km/h (wheel ${snap.totalWheelRevs ?: "—"})".format(snap.speedKmh)
        }
        val entry = DiagnosticFrame(
            id = frameCounter,
            time = timeFmt.format(Date()),
            hex = CscParser.bytesToHex(bytes),
            summary = summary,
        )
        _rawFrames.value = (listOf(entry) + _rawFrames.value).take(10)
    }

    private fun log(msg: String) {
        val line = "${timeFmt.format(Date())} $msg"
        _eventLog.value = (listOf(line) + _eventLog.value).take(12)
    }
}
