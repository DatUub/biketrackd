package com.biketrackd.app.ble

import java.util.UUID

enum class CscSensorMode { SPEED, CADENCE, DUAL, UNKNOWN }

data class CscRawMeasurement(
    val flags: Int,
    val hasWheel: Boolean,
    val hasCrank: Boolean,
    val cumulativeWheelRevs: Long? = null,
    val lastWheelEventTime: Int? = null,
    val cumulativeCrankRevs: Int? = null,
    val lastCrankEventTime: Int? = null,
    val rawHex: String,
)

data class CscFeatureInfo(
    val rawHex: String,
    val wheelRevSupported: Boolean,
    val crankRevSupported: Boolean,
    val multipleSensorLocationsSupported: Boolean,
)

data class CscTelemetrySnapshot(
    val mode: CscSensorMode = CscSensorMode.UNKNOWN,
    val speedKmh: Float = 0f,
    val wheelRpm: Float = 0f,
    val cadenceRpm: Float = 0f,
    val tripDistanceKm: Float = 0f,
    val avgMovingSpeedKmh: Float = 0f,
    val maxSpeedKmh: Float = 0f,
    val avgMovingCadenceRpm: Float = 0f,
    val maxCadenceRpm: Float = 0f,
    val tripWheelRevs: Long = 0L,
    val tripCrankRevs: Int = 0,
    val totalWheelRevs: Long? = null,
    val totalCrankRevs: Int? = null,
    val elapsedMs: Long = 0L,
    val movingMs: Long = 0L,
    val packetCount: Int = 0,
    val lastRawHex: String? = null,
    val lastFlagsHex: String? = null,
    val lastPacketAtMs: Long? = null,
    val isMoving: Boolean = false,
)

data class ReplayPacket(val delayMs: Long, val hex: String)

object BleUuids {
    val CSC_SERVICE: UUID = UUID.fromString("00001816-0000-1000-8000-00805f9b34fb")
    val CSC_MEASUREMENT: UUID = UUID.fromString("00002a5b-0000-1000-8000-00805f9b34fb")
    val CSC_FEATURE: UUID = UUID.fromString("00002a5c-0000-1000-8000-00805f9b34fb")
    val SENSOR_LOCATION: UUID = UUID.fromString("00002a5d-0000-1000-8000-00805f9b34fb")

    val BATTERY_SERVICE: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    val BATTERY_LEVEL: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")

    val DEVICE_INFO_SERVICE: UUID = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
    val MANUFACTURER_NAME: UUID = UUID.fromString("00002a29-0000-1000-8000-00805f9b34fb")
    val MODEL_NUMBER: UUID = UUID.fromString("00002a24-0000-1000-8000-00805f9b34fb")
    val FIRMWARE_REVISION: UUID = UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb")
    val SOFTWARE_REVISION: UUID = UUID.fromString("00002a28-0000-1000-8000-00805f9b34fb")

    val VENDOR_SERVICE: UUID = UUID.fromString("0000b000-0000-1000-8000-00805f9b34fb")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    val SENSOR_LOCATIONS: Map<Int, String> = mapOf(
        0 to "Other",
        1 to "Top of shoe",
        2 to "In shoe",
        3 to "Hip",
        4 to "Front wheel",
        5 to "Left crank",
        6 to "Right crank",
        7 to "Left pedal",
        8 to "Right pedal",
        9 to "Front hub",
        10 to "Rear dropout",
        11 to "Chainstay",
        12 to "Rear wheel",
        13 to "Rear hub",
        14 to "Chest",
        15 to "Spider",
        16 to "Chain ring",
    )
}

object CscParser {
    /**
     * Exact 10 CSC Measurement (0x2A5B) notification frames captured live from
     * CYCLAMI-SPD (D3:14:F6:EC:F0:38, MeiLanKeJi C1-A V5.02) on 2026-12-28.
     */
    val REAL_C1_REPLAY_PACKETS: List<ReplayPacket> = listOf(
        ReplayPacket(0L, "01 76 00 00 00 9a 71"),
        ReplayPacket(1036L, "01 77 00 00 00 97 74"),
        ReplayPacket(990L, "01 77 00 00 00 97 74"),
        ReplayPacket(991L, "01 77 00 00 00 97 74"),
        ReplayPacket(990L, "01 79 00 00 00 5a 7d"),
        ReplayPacket(989L, "01 79 00 00 00 5a 7d"),
        ReplayPacket(1035L, "01 7a 00 00 00 a1 82"),
        ReplayPacket(990L, "01 7b 00 00 00 b0 88"),
        ReplayPacket(991L, "01 7b 00 00 00 b0 88"),
        ReplayPacket(989L, "01 7b 00 00 00 b0 88"),
    )

    private fun readUint16LE(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8)
    }

    private fun readUint32LE(bytes: ByteArray, offset: Int): Long {
        return ((bytes[offset].toLong() and 0xffL)) or
            ((bytes[offset + 1].toLong() and 0xffL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xffL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xffL) shl 24)
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString(" ") { b -> "%02x".format(b.toInt() and 0xff) }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(Regex("[^0-9a-fA-F]"), "")
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    fun decodeUtf8(bytes: ByteArray): String =
        bytes.toString(Charsets.UTF_8).trimEnd('\u0000')

    fun decodeCscFeature(bytes: ByteArray): CscFeatureInfo? {
        if (bytes.size < 2) return null
        val bits = readUint16LE(bytes, 0)
        return CscFeatureInfo(
            rawHex = "0x%04X".format(bits),
            wheelRevSupported = (bits and 0x01) != 0,
            crankRevSupported = (bits and 0x02) != 0,
            multipleSensorLocationsSupported = (bits and 0x04) != 0,
        )
    }

    /**
     * MeiLanKeJi C1-A puts its own 6-byte MAC address (little-endian / reversed)
     * at the start of Manufacturer Data instead of a registered SIG Company ID.
     */
    fun decodeCyclamiManufacturerMac(rawBytes: ByteArray?): String? {
        if (rawBytes == null || rawBytes.size < 6) return null
        return (5 downTo 0).joinToString(":") { i ->
            "%02X".format(rawBytes[i].toInt() and 0xff)
        }
    }

    fun encodeCrankPacket(cumCrankRevs: Int, crankEventTimeTicks: Int): ByteArray {
        val revs = cumCrankRevs and 0xffff
        val ticks = crankEventTimeTicks and 0xffff
        return byteArrayOf(
            0x02,
            (revs and 0xff).toByte(),
            ((revs shr 8) and 0xff).toByte(),
            (ticks and 0xff).toByte(),
            ((ticks shr 8) and 0xff).toByte(),
        )
    }

    fun parseMeasurement(bytes: ByteArray): CscRawMeasurement? {
        if (bytes.isEmpty()) return null
        val flags = bytes[0].toInt() and 0xff
        val hasWheel = (flags and 0x01) != 0
        val hasCrank = (flags and 0x02) != 0
        var offset = 1

        var cumWheelRevs: Long? = null
        var lastWheelTime: Int? = null
        var cumCrankRevs: Int? = null
        var lastCrankTime: Int? = null

        if (hasWheel) {
            if (bytes.size < offset + 6) return null
            cumWheelRevs = readUint32LE(bytes, offset)
            lastWheelTime = readUint16LE(bytes, offset + 4)
            offset += 6
        }

        if (hasCrank) {
            if (bytes.size < offset + 4) return null
            cumCrankRevs = readUint16LE(bytes, offset)
            lastCrankTime = readUint16LE(bytes, offset + 2)
        }

        return CscRawMeasurement(
            flags = flags,
            hasWheel = hasWheel,
            hasCrank = hasCrank,
            cumulativeWheelRevs = cumWheelRevs,
            lastWheelEventTime = lastWheelTime,
            cumulativeCrankRevs = cumCrankRevs,
            lastCrankEventTime = lastCrankTime,
            rawHex = bytesToHex(bytes),
        )
    }
}

/**
 * Stateful CSC telemetry tracker verified against CYCLAMI C1-A (V5.02).
 * Handles 16-bit 1/1024s rollover, SPD/CAD mode auto-detection, and
 * stationary 1 Hz duplicate packets (dRevs=0, dTicks=0).
 */
class CscTelemetryTracker(
    wheelCircumferenceMm: Int = 2136,
    staleZeroSeconds: Int = 3,
) {
    private var wheelCircumferenceMm: Int = wheelCircumferenceMm.coerceAtLeast(300)
    private var staleZeroMs: Long = (staleZeroSeconds.coerceAtLeast(1)) * 1000L
    private var isRecording: Boolean = true

    private var prevWheelRevs: Long? = null
    private var prevWheelTime: Int? = null
    private var prevCrankRevs: Int? = null
    private var prevCrankTime: Int? = null

    private var mode: CscSensorMode = CscSensorMode.UNKNOWN
    private var speedKmh: Float = 0f
    private var wheelRpm: Float = 0f
    private var cadenceRpm: Float = 0f
    private var tripDistanceKm: Float = 0f
    private var maxSpeedKmh: Float = 0f
    private var maxCadenceRpm: Float = 0f
    private var tripWheelRevs: Long = 0L
    private var tripCrankRevs: Int = 0
    private var totalWheelRevs: Long? = null
    private var totalCrankRevs: Int? = null

    private var elapsedMs: Long = 0L
    private var movingMs: Long = 0L
    private var cadenceSampleSum: Float = 0f
    private var cadenceSampleCount: Int = 0
    private var packetCount: Int = 0

    private var lastRawHex: String? = null
    private var lastFlagsHex: String? = null
    private var lastPacketAtMs: Long? = null
    private var lastMotionAtMs: Long? = null
    private var lastTickAtMs: Long? = null

    companion object {
        private const val MAX_PLAUSIBLE_WHEEL_DELTA = 200L
        private const val MAX_PLAUSIBLE_CRANK_DELTA = 40
        private const val MAX_PLAUSIBLE_SPEED_KMH = 130f
        private const val MAX_PLAUSIBLE_CADENCE_RPM = 250f
    }

    fun updateOptions(wheelCircumferenceMm: Int? = null, staleZeroSeconds: Int? = null) {
        if (wheelCircumferenceMm != null && wheelCircumferenceMm >= 300) {
            this.wheelCircumferenceMm = wheelCircumferenceMm
        }
        if (staleZeroSeconds != null && staleZeroSeconds >= 1) {
            this.staleZeroMs = staleZeroSeconds * 1000L
        }
    }

    fun setRecording(recording: Boolean) {
        isRecording = recording
        if (!recording) lastTickAtMs = null
    }

    fun resetRide(): CscTelemetrySnapshot {
        tripDistanceKm = 0f
        maxSpeedKmh = 0f
        maxCadenceRpm = 0f
        tripWheelRevs = 0L
        tripCrankRevs = 0
        elapsedMs = 0L
        movingMs = 0L
        cadenceSampleSum = 0f
        cadenceSampleCount = 0
        lastTickAtMs = null
        return snapshot()
    }

    fun resetSession(): CscTelemetrySnapshot {
        prevWheelRevs = null
        prevWheelTime = null
        prevCrankRevs = null
        prevCrankTime = null
        mode = CscSensorMode.UNKNOWN
        speedKmh = 0f
        wheelRpm = 0f
        cadenceRpm = 0f
        totalWheelRevs = null
        totalCrankRevs = null
        packetCount = 0
        lastRawHex = null
        lastFlagsHex = null
        lastPacketAtMs = null
        lastMotionAtMs = null
        lastTickAtMs = null
        return resetRide()
    }

    fun ingest(bytes: ByteArray, receivedAtMs: Long): CscTelemetrySnapshot {
        val parsed = CscParser.parseMeasurement(bytes) ?: return snapshot()
        advanceTimers(receivedAtMs)

        packetCount += 1
        lastRawHex = parsed.rawHex
        lastFlagsHex = "0x%02X".format(parsed.flags)
        lastPacketAtMs = receivedAtMs

        mode = when {
            parsed.hasWheel && parsed.hasCrank -> CscSensorMode.DUAL
            parsed.hasWheel -> CscSensorMode.SPEED
            parsed.hasCrank -> CscSensorMode.CADENCE
            else -> mode
        }

        var gotMotion = false

        if (parsed.hasWheel && parsed.cumulativeWheelRevs != null && parsed.lastWheelEventTime != null) {
            val curRevs = parsed.cumulativeWheelRevs
            val curTime = parsed.lastWheelEventTime
            totalWheelRevs = curRevs

            val pRevs = prevWheelRevs
            val pTime = prevWheelTime
            if (pRevs != null && pTime != null) {
                val dRevs = (curRevs - pRevs) and 0xffffffffL
                val dTicks = (curTime - pTime) and 0xffff
                val dtSec = dTicks / 1024.0
                if (dRevs in 1..MAX_PLAUSIBLE_WHEEL_DELTA && dtSec > 0.0) {
                    val rps = dRevs / dtSec
                    val nextSpeedKmh = (rps * (wheelCircumferenceMm / 1000.0) * 3.6).toFloat()
                    if (nextSpeedKmh <= MAX_PLAUSIBLE_SPEED_KMH) {
                        wheelRpm = (rps * 60.0).toFloat()
                        speedKmh = nextSpeedKmh
                        gotMotion = true
                        lastMotionAtMs = receivedAtMs

                        if (isRecording) {
                            tripWheelRevs += dRevs
                            tripDistanceKm += ((dRevs * wheelCircumferenceMm) / 1_000_000.0).toFloat()
                            movingMs += (dtSec * 1000.0).toLong()
                            if (nextSpeedKmh > maxSpeedKmh) maxSpeedKmh = nextSpeedKmh
                        }
                    }
                }
            }
            prevWheelRevs = curRevs
            prevWheelTime = curTime
        }

        if (parsed.hasCrank && parsed.cumulativeCrankRevs != null && parsed.lastCrankEventTime != null) {
            val curRevs = parsed.cumulativeCrankRevs
            val curTime = parsed.lastCrankEventTime
            totalCrankRevs = curRevs

            val pRevs = prevCrankRevs
            val pTime = prevCrankTime
            if (pRevs != null && pTime != null) {
                val dRevs = (curRevs - pRevs) and 0xffff
                val dTicks = (curTime - pTime) and 0xffff
                val dtSec = dTicks / 1024.0
                if (dRevs in 1..MAX_PLAUSIBLE_CRANK_DELTA && dtSec > 0.0) {
                    val rpm = ((dRevs / dtSec) * 60.0).toFloat()
                    if (rpm <= MAX_PLAUSIBLE_CADENCE_RPM) {
                        cadenceRpm = rpm
                        gotMotion = true
                        lastMotionAtMs = receivedAtMs

                        if (isRecording) {
                            tripCrankRevs += dRevs
                            cadenceSampleSum += rpm
                            cadenceSampleCount += 1
                            if (rpm > maxCadenceRpm) maxCadenceRpm = rpm
                            if (!parsed.hasWheel) {
                                movingMs += (dtSec * 1000.0).toLong()
                            }
                        }
                    }
                }
            }
            prevCrankRevs = curRevs
            prevCrankTime = curTime
        }

        if (!gotMotion) applyStaleZero(receivedAtMs)
        return snapshot()
    }

    fun tick(nowMs: Long): CscTelemetrySnapshot {
        advanceTimers(nowMs)
        applyStaleZero(nowMs)
        return snapshot()
    }

    private fun advanceTimers(nowMs: Long) {
        val last = lastTickAtMs
        if (isRecording && last != null && nowMs > last) {
            val delta = nowMs - last
            if (delta < 10_000L) elapsedMs += delta
        }
        lastTickAtMs = nowMs
    }

    private fun applyStaleZero(nowMs: Long) {
        val lastMotion = lastMotionAtMs
        if (lastMotion == null || nowMs - lastMotion >= staleZeroMs) {
            speedKmh = 0f
            wheelRpm = 0f
            cadenceRpm = 0f
        }
    }

    fun snapshot(): CscTelemetrySnapshot {
        val movingHours = movingMs / 3_600_000.0
        val avgSpeed = if (movingHours > 0.0) (tripDistanceKm / movingHours).toFloat() else 0f
        val avgCadence = if (cadenceSampleCount > 0) cadenceSampleSum / cadenceSampleCount else 0f
        return CscTelemetrySnapshot(
            mode = mode,
            speedKmh = speedKmh,
            wheelRpm = wheelRpm,
            cadenceRpm = cadenceRpm,
            tripDistanceKm = tripDistanceKm,
            avgMovingSpeedKmh = avgSpeed,
            maxSpeedKmh = maxSpeedKmh,
            avgMovingCadenceRpm = avgCadence,
            maxCadenceRpm = maxCadenceRpm,
            tripWheelRevs = tripWheelRevs,
            tripCrankRevs = tripCrankRevs,
            totalWheelRevs = totalWheelRevs,
            totalCrankRevs = totalCrankRevs,
            elapsedMs = elapsedMs,
            movingMs = movingMs,
            packetCount = packetCount,
            lastRawHex = lastRawHex,
            lastFlagsHex = lastFlagsHex,
            lastPacketAtMs = lastPacketAtMs,
            isMoving = speedKmh > 0.1f || cadenceRpm > 0.1f,
        )
    }
}
