package com.biketrackd.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.biketrackd.app.R
import com.biketrackd.app.ble.BleConnectionStatus
import com.biketrackd.app.ble.CscSensorMode
import com.biketrackd.app.ble.CyclamiBleManager
import com.biketrackd.app.cycling.DRIVETRAIN_PRESETS
import com.biketrackd.app.cycling.DrivetrainConfig
import com.biketrackd.app.cycling.GearDirection
import com.biketrackd.app.cycling.GearEstimateStatus
import com.biketrackd.app.cycling.WHEEL_PRESETS
import com.biketrackd.app.cycling.normalizeDrivetrain
import com.biketrackd.app.cycling.parseTeethInput
import com.biketrackd.app.data.UnitFormatter
import com.biketrackd.app.data.UnitPreferences
import com.biketrackd.app.location.LocationRepository
import com.biketrackd.app.ui.components.ScreenHeader
import com.biketrackd.app.ui.theme.SpeedLow
import com.biketrackd.app.ui.theme.WarningAmber
import com.biketrackd.app.ui.theme.WarningRed

private fun formatElapsed(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0) "%d:%02d:%02d".format(hrs, mins, secs) else "%02d:%02d".format(mins, secs)
}

@Composable
fun SensorsGearsScreen(
    onMenuClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Column(modifier = modifier.fillMaxSize()) {
        ScreenHeader(
            title = stringResource(R.string.screen_sensors),
            onMenuClick = onMenuClick,
        )

        TabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Gears & Wheel RPM", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("CYCLAMI C1 BLE", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }

        when (selectedTab) {
            0 -> GearsTabContent()
            else -> BleSensorTabContent()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GearsTabContent() {
    val context = LocalContext.current
    val unitSystem = UnitPreferences.get(context)
    val locationState by LocationRepository.state.collectAsState()
    val cscState by CyclamiBleManager.cscState.collectAsState()
    val gearState by CyclamiBleManager.gearState.collectAsState()
    val wheelCircMm by CyclamiBleManager.wheelCircumferenceMm.collectAsState()
    val drivetrain by CyclamiBleManager.drivetrain.collectAsState()
    val gpsWheelRpm by CyclamiBleManager.gpsWheelRpm.collectAsState()
    val isGearedDemo by CyclamiBleManager.isGearedDemoActive.collectAsState()
    val demoLabel by CyclamiBleManager.demoLabel.collectAsState()

    val hasSensorWheel = cscState.mode == CscSensorMode.SPEED || cscState.mode == CscSensorMode.DUAL
    val effectiveWheelRpm = if (hasSensorWheel && !isGearedDemo) cscState.wheelRpm else gpsWheelRpm
    val wheelSource = when {
        isGearedDemo -> "DEMO"
        hasSensorWheel -> "C1 SPD"
        else -> "GPS"
    }

    var frontInput by remember(drivetrain) { mutableStateOf(drivetrain.frontTeeth.joinToString(", ")) }
    var rearInput by remember(drivetrain) { mutableStateOf(drivetrain.rearTeeth.joinToString(", ")) }
    var inputError by remember { mutableStateOf<String?>(null) }

    val parsedFront = parseTeethInput(frontInput)
    val parsedRear = parseTeethInput(rearInput)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Live Gear Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "ESTIMATED GEAR",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val (statusLabel, statusColor) = when (gearState.status) {
                        GearEstimateStatus.LOCKED -> "LOCKED" to SpeedLow
                        GearEstimateStatus.COASTING -> "COASTING" to MaterialTheme.colorScheme.primary
                        GearEstimateStatus.UNCERTAIN -> "ESTIMATING" to WarningAmber
                        GearEstimateStatus.STOPPED -> "STOPPED" to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = statusColor,
                    )
                }

                Text(
                    text = gearState.currentGear?.label ?: "—",
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Text(
                    text = gearState.currentGear?.let { g ->
                        "Front ${g.frontIndex}/${drivetrain.frontTeeth.size} · Rear ${g.rearIndex}/${drivetrain.rearTeeth.size} (${g.positionLabel})"
                    } ?: "Pedal above 25 RPM and 5.4 km/h (with GPS + C1 Cadence) to lock gear",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MiniStatBox("WHEEL RPM", "%.0f".format(effectiveWheelRpm), wheelSource, Modifier.weight(1f))
                    MiniStatBox("CRANK RPM", "%.0f".format(cscState.cadenceRpm), "C1 CAD", Modifier.weight(1f))
                    MiniStatBox(
                        "RATIO",
                        gearState.smoothedRatio?.let { "%.2f×".format(it) } ?: "—",
                        gearState.relativeErrorPct?.let { "±%.1f%%".format(it) } ?: "$wheelCircMm mm",
                        Modifier.weight(1f),
                    )
                }

                gearState.currentGear?.let { g ->
                    Text(
                        text = "%.2f m/rev · %.1f gear in · GPS %.1f %s".format(
                            g.metersOfDevelopment,
                            g.gearInches,
                            UnitFormatter.speedKmhToUnit(locationState.speedKmh, unitSystem),
                            UnitFormatter.speedUnit(unitSystem),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isGearedDemo) {
                        Button(
                            onClick = { CyclamiBleManager.stopDemos() },
                            colors = ButtonDefaults.buttonColors(containerColor = WarningRed),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(demoLabel?.let { "Stop Demo · $it" } ?: "Stop Demo", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        Button(
                            onClick = { CyclamiBleManager.startGearedRideDemo() },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Simulate Geared Ride")
                        }
                    }
                    OutlinedButton(onClick = { CyclamiBleManager.resetRideMetrics() }) {
                        Text("Reset")
                    }
                }
            }
        }

        // Swap Overview
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Swap Overview", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MiniStatBox("SWAPS", "${gearState.totalSwaps}", "total", Modifier.weight(1f))
                    MiniStatBox("UP ↑", "${gearState.upshifts}", "harder", Modifier.weight(1f))
                    MiniStatBox("DOWN ↓", "${gearState.downshifts}", "easier", Modifier.weight(1f))
                    MiniStatBox("F / R", "${gearState.frontSwaps}/${gearState.rearSwaps}", if (gearState.bothSwaps > 0) "+${gearState.bothSwaps} both" else "derail.", Modifier.weight(1f))
                }
                gearState.mostUsedGear?.let {
                    Text(
                        text = "Most used gear: ${it.label} (pos ${it.positionLabel})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Time in Gear
        if (gearState.gearUsage.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Time in Gear", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    gearState.gearUsage.forEach { entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    text = "${entry.gear.label} (${entry.gear.positionLabel})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "${formatElapsed(entry.timeMs)} · %.0f%%".format(entry.sharePct),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            LinearProgressIndicator(
                                progress = { (entry.sharePct / 100f).coerceIn(0.03f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                            )
                        }
                    }
                }
            }
        }

        // When the Bike Swapped (Timeline)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "When the Bike Swapped (${gearState.shifts.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (gearState.shifts.isEmpty()) {
                    Text(
                        text = "No gear swaps yet. Ride with GPS + C1 Cadence or tap Simulate Geared Ride.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    gearState.shifts.asReversed().forEach { ev ->
                        val (dirLabel, dirColor) = when (ev.direction) {
                            GearDirection.INITIAL -> "LOCK" to MaterialTheme.colorScheme.primary
                            GearDirection.UPSHIFT -> "↑ UP" to SpeedLow
                            GearDirection.DOWNSHIFT -> "↓ DOWN" to WarningAmber
                        }
                        val transition = ev.fromGear?.let { "${it.label} → ${ev.toGear.label}" } ?: ev.toGear.label
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(transition, fontWeight = FontWeight.Bold)
                                Text(dirLabel, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = dirColor)
                            }
                            Text(
                                text = "%s · %.2f %s · %.1f %s · %.0f rpm · %s".format(
                                    formatElapsed(ev.rideElapsedMs),
                                    UnitFormatter.distanceMetersToUnit(ev.distanceKm * 1000f, unitSystem),
                                    UnitFormatter.distanceUnit(unitSystem),
                                    UnitFormatter.speedKmhToUnit(ev.speedKmh, unitSystem),
                                    UnitFormatter.speedUnit(unitSystem),
                                    ev.cadenceRpm,
                                    ev.shiftType.name,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Drivetrain Setup (saved per selected bike)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Bike Drivetrain (Front & Rear)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = "Active: ${drivetrain.name} (${drivetrain.frontTeeth.size}×${drivetrain.rearTeeth.size} = ${drivetrain.frontTeeth.size * drivetrain.rearTeeth.size} gears). Saved per bike.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DRIVETRAIN_PRESETS.forEach { preset ->
                        val active = preset.frontTeeth == drivetrain.frontTeeth && preset.rearTeeth == drivetrain.rearTeeth
                        if (active) {
                            Button(onClick = { inputError = null; CyclamiBleManager.updateDrivetrain(preset) }) {
                                Text(preset.name, style = MaterialTheme.typography.labelSmall)
                            }
                        } else {
                            OutlinedButton(onClick = { inputError = null; CyclamiBleManager.updateDrivetrain(preset) }) {
                                Text(preset.name, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = frontInput,
                    onValueChange = { frontInput = it },
                    label = { Text("Front chainrings (teeth, e.g. 34, 50)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = rearInput,
                    onValueChange = { rearInput = it },
                    label = { Text("Rear cassette cogs (teeth, comma-separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                inputError?.let {
                    Text(it, color = WarningRed, style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = {
                        if (parsedFront.isEmpty() || parsedRear.isEmpty()) {
                            inputError = "Enter valid tooth counts (9–70) for both front and rear."
                        } else {
                            inputError = null
                            CyclamiBleManager.updateDrivetrain(
                                normalizeDrivetrain(
                                    DrivetrainConfig("Custom ${parsedFront.size}×${parsedRear.size}", parsedFront, parsedRear)
                                )
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Apply Custom Gears (${parsedFront.size}×${parsedRear.size} = ${parsedFront.size * parsedRear.size})")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BleSensorTabContent() {
    val context = LocalContext.current
    val isScanning by CyclamiBleManager.isScanning.collectAsState()
    val status by CyclamiBleManager.connectionStatus.collectAsState()
    val devices by CyclamiBleManager.discoveredDevices.collectAsState()
    val details by CyclamiBleManager.connectedDetails.collectAsState()
    val cscState by CyclamiBleManager.cscState.collectAsState()
    val lastError by CyclamiBleManager.lastError.collectAsState()
    val frames by CyclamiBleManager.rawFrames.collectAsState()
    val logs by CyclamiBleManager.eventLog.collectAsState()
    val mfgHex by CyclamiBleManager.lastManufacturerHex.collectAsState()
    val mfgMac by CyclamiBleManager.lastManufacturerMac.collectAsState()
    val isReplay by CyclamiBleManager.isReplayActive.collectAsState()
    val wheelCircMm by CyclamiBleManager.wheelCircumferenceMm.collectAsState()

    var showAll by remember { mutableStateOf(false) }
    var circInput by remember(wheelCircMm) { mutableStateOf(wheelCircMm.toString()) }

    val requiredBlePerms = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION,
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    fun hasBlePerms(): Boolean = requiredBlePerms.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    var permsGranted by remember { mutableStateOf(hasBlePerms()) }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        permsGranted = result.values.all { it }
        if (permsGranted) CyclamiBleManager.startScan(15)
    }

    LaunchedEffect(Unit) {
        permsGranted = hasBlePerms()
    }

    val visibleDevices = if (showAll) {
        devices
    } else {
        devices.filter { it.isCyclami || it.isCscSensor || it.address == details?.address }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Why isn't the C1 in Android Bluetooth Settings?",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    "• Do NOT pair in OS Settings — the C1 is BLE-only (Flags 0x06). Scan here.\n" +
                        "• Spin the crank/wheel or tap its button to wake (White LED = CAD, Green LED = SPD).\n" +
                        "• Keep Nearby Devices, Location permission, and system GPS ON.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }

        // Connected Card
        if (status == BleConnectionStatus.CONNECTED || isReplay) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(details?.name ?: "CYCLAMI C1", fontWeight = FontWeight.Bold)
                        Text(
                            if (isReplay) "REPLAY" else "CONNECTED",
                            color = SpeedLow,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text("Mode: ${cscState.mode} · Cadence %.0f rpm · Wheel %.0f rpm".format(cscState.cadenceRpm, cscState.wheelRpm), style = MaterialTheme.typography.bodySmall)
                    details?.let { d ->
                        Text("Address: ${d.address}", style = MaterialTheme.typography.bodySmall)
                        Text("Mfr: ${d.manufacturer ?: "—"} · Model: ${d.model ?: "—"} · FW: ${d.firmware ?: "—"}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Battery (0x2A19): ${d.batteryPercent?.let { if (it == 0) "0% (unreported/low)" else "$it%" } ?: "—"} · Location: ${d.sensorLocation ?: "—"}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "CSC Feature: ${d.cscFeature?.rawHex ?: "—"} · Vendor 0xB000: ${if (d.hasVendorService) "Yes" else "No"}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { if (isReplay) CyclamiBleManager.stopDemos() else CyclamiBleManager.disconnect() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (isReplay) "Stop Replay" else "Disconnect Sensor")
                    }
                }
            }
        }

        // Scanner Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Nearby BLE Sensors", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        if (permsGranted) "PERMS OK" else "NEED PERMS",
                        color = if (permsGranted) SpeedLow else WarningAmber,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (isScanning) {
                                CyclamiBleManager.stopScan()
                            } else if (!hasBlePerms()) {
                                permLauncher.launch(requiredBlePerms)
                            } else {
                                CyclamiBleManager.startScan(15)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (isScanning) "Stop Scan" else "Scan 15s (Unfiltered)")
                    }
                    OutlinedButton(
                        onClick = {
                            if (isReplay) CyclamiBleManager.stopDemos()
                            else CyclamiBleManager.startRealCaptureReplay()
                        },
                    ) {
                        Text(if (isReplay) "Stop" else "Replay C1")
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Show all nearby BLE devices (${devices.size})", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = showAll, onCheckedChange = { showAll = it })
                }

                if (!permsGranted) {
                    OutlinedButton(
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Open App Settings")
                    }
                }

                lastError?.let {
                    Text(it, color = WarningRed, style = MaterialTheme.typography.bodySmall)
                }

                if (visibleDevices.isEmpty()) {
                    Text(
                        if (isScanning) "Scanning… spin the C1 crank or wheel now."
                        else "No CYCLAMI or 0x1816 CSC sensors found yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    visibleDevices.forEach { d ->
                        val isThisConnected = status == BleConnectionStatus.CONNECTED && details?.address == d.address
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .clickable {
                                    if (isThisConnected) CyclamiBleManager.disconnect()
                                    else CyclamiBleManager.connect(d)
                                }
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(d.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${d.address} · ${d.rssi} dBm" +
                                        (if (d.inferredMode != CscSensorMode.UNKNOWN) " · ${d.inferredMode}" else "") +
                                        (if (d.isCscSensor) " · 0x1816" else ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (isThisConnected) "DROP" else "CONNECT",
                                color = if (isThisConnected) WarningRed else MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }

        // Wheel Circumference Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Wheel Circumference (GPS & Speed Mode)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    WHEEL_PRESETS.forEach { preset ->
                        val active = wheelCircMm == preset.circumferenceMm
                        if (active) {
                            Button(onClick = { CyclamiBleManager.updateWheelCircumference(preset.circumferenceMm) }) {
                                Text("${preset.label} (${preset.circumferenceMm})", style = MaterialTheme.typography.labelSmall)
                            }
                        } else {
                            OutlinedButton(onClick = { CyclamiBleManager.updateWheelCircumference(preset.circumferenceMm) }) {
                                Text("${preset.label} (${preset.circumferenceMm})", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = circInput,
                        onValueChange = { circInput = it },
                        label = { Text("Custom mm") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = {
                        circInput.trim().toIntOrNull()?.let { CyclamiBleManager.updateWheelCircumference(it) }
                    }) {
                        Text("Set")
                    }
                }
            }
        }

        // Raw Diagnostics Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Live BLE Diagnostics", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (mfgHex != null) {
                    Text("Mfg Data: $mfgHex", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    if (mfgMac != null) {
                        Text("Decoded reversed MAC: $mfgMac", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (frames.isEmpty()) {
                    Text("No 0x2A5B packets yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    frames.forEach { f ->
                        Text(
                            "${f.hex}  (${f.time} · ${f.summary})",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (logs.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    logs.forEach { line ->
                        Text("• $line", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniStatBox(label: String, value: String, sub: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
