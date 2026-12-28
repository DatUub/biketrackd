package com.biketrackd.app.cycling

import kotlin.math.PI
import kotlin.math.abs

data class WheelPreset(val id: String, val label: String, val circumferenceMm: Int)

val WHEEL_PRESETS: List<WheelPreset> = listOf(
    WheelPreset("700x23c", "700×23c", 2096),
    WheelPreset("700x25c", "700×25c", 2105),
    WheelPreset("700x28c", "700×28c", 2136),
    WheelPreset("700x32c", "700×32c", 2155),
    WheelPreset("700x38c", "700×38c", 2180),
    WheelPreset("26x2.0", "26×2.0\"", 2055),
    WheelPreset("27.5x2.1", "27.5×2.1\"", 2148),
    WheelPreset("29x2.1", "29×2.1\"", 2288),
)

data class DrivetrainConfig(
    val name: String,
    /** Sorted ascending: index 0 (position 1) is smallest/easiest chainring. */
    val frontTeeth: List<Int>,
    /** Sorted descending: index 0 (position 1) is largest/easiest cog. */
    val rearTeeth: List<Int>,
)

val DRIVETRAIN_PRESETS: List<DrivetrainConfig> = listOf(
    DrivetrainConfig(
        name = "Road 2×11 Compact (50/34 · 11-32)",
        frontTeeth = listOf(34, 50),
        rearTeeth = listOf(32, 28, 25, 22, 20, 18, 16, 14, 13, 12, 11),
    ),
    DrivetrainConfig(
        name = "Road 2×11 Mid-Compact (52/36 · 11-28)",
        frontTeeth = listOf(36, 52),
        rearTeeth = listOf(28, 25, 23, 21, 19, 17, 15, 14, 13, 12, 11),
    ),
    DrivetrainConfig(
        name = "Gravel / MTB 1×11 (40 · 11-42)",
        frontTeeth = listOf(40),
        rearTeeth = listOf(42, 37, 32, 28, 24, 21, 19, 17, 15, 13, 11),
    ),
    DrivetrainConfig(
        name = "Hybrid 3×8 (48/38/28 · 11-32)",
        frontTeeth = listOf(28, 38, 48),
        rearTeeth = listOf(32, 28, 24, 21, 18, 15, 13, 11),
    ),
    DrivetrainConfig(
        name = "Commuter 3×7 (48/38/28 · 14-28)",
        frontTeeth = listOf(28, 38, 48),
        rearTeeth = listOf(28, 24, 22, 20, 18, 16, 14),
    ),
    DrivetrainConfig(
        name = "Single Speed (46 · 16)",
        frontTeeth = listOf(46),
        rearTeeth = listOf(16),
    ),
)

private val DEFAULT_FRONT = listOf(34, 50)
private val DEFAULT_REAR = listOf(32, 28, 25, 22, 20, 18, 16, 14, 13, 12, 11)

fun wheelRpmFromSpeedKmh(speedKmh: Float, wheelCircumferenceMm: Int): Float {
    if (speedKmh <= 0f || wheelCircumferenceMm <= 0) return 0f
    val speedMps = speedKmh / 3.6
    val circumferenceM = wheelCircumferenceMm / 1000.0
    return ((speedMps / circumferenceM) * 60.0).toFloat()
}

fun parseTeethInput(text: String): List<Int> {
    val seen = LinkedHashSet<Int>()
    text.split(Regex("[,\\s/;|]+")).forEach { token ->
        val n = token.trim().toIntOrNull()
        if (n != null && n in 9..70) seen.add(n)
    }
    return seen.toList()
}

fun normalizeDrivetrain(config: DrivetrainConfig): DrivetrainConfig {
    val front = config.frontTeeth.filter { it in 9..70 }.distinct().sorted()
        .ifEmpty { DEFAULT_FRONT }
    val rear = config.rearTeeth.filter { it in 9..70 }.distinct().sortedDescending()
        .ifEmpty { DEFAULT_REAR }
    return DrivetrainConfig(
        name = config.name.trim().ifEmpty { "Custom ${front.size}×${rear.size}" },
        frontTeeth = front,
        rearTeeth = rear,
    )
}

data class GearCombo(
    val id: String,
    val label: String,
    val positionLabel: String,
    val frontTeeth: Int,
    val rearTeeth: Int,
    val frontIndex: Int,
    val rearIndex: Int,
    val ratio: Double,
    val metersOfDevelopment: Double,
    val gearInches: Double,
    val crossChainPenalty: Double,
)

fun buildGearTable(config: DrivetrainConfig, wheelCircumferenceMm: Int): List<GearCombo> {
    val norm = normalizeDrivetrain(config)
    val circM = wheelCircumferenceMm / 1000.0
    val wheelDiameterIn = wheelCircumferenceMm / PI / 25.4
    val numFront = norm.frontTeeth.size
    val numRear = norm.rearTeeth.size

    val combos = mutableListOf<GearCombo>()
    norm.frontTeeth.forEachIndexed { fIdx, fTeeth ->
        norm.rearTeeth.forEachIndexed { rIdx, rTeeth ->
            val ratio = fTeeth.toDouble() / rTeeth.toDouble()
            val extremeBigBig = numFront >= 2 && numRear >= 5 && fIdx == numFront - 1 && rIdx == 0
            val extremeSmallSmall = numFront >= 2 && numRear >= 5 && fIdx == 0 && rIdx == numRear - 1
            combos.add(
                GearCombo(
                    id = "${fTeeth}x${rTeeth}",
                    label = "${fTeeth}×${rTeeth}",
                    positionLabel = "${fIdx + 1}-${rIdx + 1}",
                    frontTeeth = fTeeth,
                    rearTeeth = rTeeth,
                    frontIndex = fIdx + 1,
                    rearIndex = rIdx + 1,
                    ratio = ratio,
                    metersOfDevelopment = ratio * circM,
                    gearInches = ratio * wheelDiameterIn,
                    crossChainPenalty = if (extremeBigBig || extremeSmallSmall) 0.025 else 0.0,
                )
            )
        }
    }
    return combos
}

enum class GearDirection { INITIAL, UPSHIFT, DOWNSHIFT }
enum class GearShiftType { INITIAL, REAR, FRONT, BOTH }
enum class GearEstimateStatus { LOCKED, COASTING, STOPPED, UNCERTAIN }

data class GearShiftEvent(
    val id: Int,
    val timestampMs: Long,
    val rideElapsedMs: Long,
    val distanceKm: Float,
    val fromGear: GearCombo?,
    val toGear: GearCombo,
    val direction: GearDirection,
    val shiftType: GearShiftType,
    val observedRatio: Double,
    val cadenceRpm: Float,
    val speedKmh: Float,
    val wheelRpm: Float,
    val highConfidence: Boolean,
)

data class GearUsageEntry(
    val gear: GearCombo,
    val timeMs: Long,
    val sharePct: Float,
)

data class GearTrackerSnapshot(
    val status: GearEstimateStatus = GearEstimateStatus.STOPPED,
    val currentGear: GearCombo? = null,
    val observedRatio: Double? = null,
    val smoothedRatio: Double? = null,
    val relativeErrorPct: Double? = null,
    val highConfidence: Boolean? = null,
    val shifts: List<GearShiftEvent> = emptyList(),
    val totalSwaps: Int = 0,
    val upshifts: Int = 0,
    val downshifts: Int = 0,
    val frontSwaps: Int = 0,
    val rearSwaps: Int = 0,
    val bothSwaps: Int = 0,
    val gearUsage: List<GearUsageEntry> = emptyList(),
    val mostUsedGear: GearCombo? = null,
)

data class GearSampleInput(
    val wheelRpm: Float,
    val crankRpm: Float,
    val speedKmh: Float,
    val timestampMs: Long,
    val rideElapsedMs: Long,
    val distanceKm: Float,
    val isRecording: Boolean,
)

/**
 * Estimates active front×rear gear from Wheel RPM / Crank RPM,
 * ignores coasting/stopped states, debounces noisy frames via median-of-3 +
 * debounce-of-2, applies chainring hysteresis, and logs every gear swap.
 */
class GearShiftTracker(
    drivetrain: DrivetrainConfig = DRIVETRAIN_PRESETS.first(),
    wheelCircumferenceMm: Int = 2136,
    private val minCadenceRpm: Float = 25f,
    private val minSpeedKmh: Float = 5.4f,
    private val windowSize: Int = 3,
    private val debounceCount: Int = 2,
    private val maxRelativeError: Double = 0.12,
) {
    private var drivetrain: DrivetrainConfig = normalizeDrivetrain(drivetrain)
    private var wheelCircumferenceMm: Int = wheelCircumferenceMm
    private var gears: List<GearCombo> = buildGearTable(this.drivetrain, this.wheelCircumferenceMm)
    private var gearById: Map<String, GearCombo> = gears.associateBy { it.id }

    private var status: GearEstimateStatus = GearEstimateStatus.STOPPED
    private var currentGear: GearCombo? = null
    private val ratioWindow = ArrayDeque<Double>()
    private var observedRatio: Double? = null
    private var smoothedRatio: Double? = null
    private var relativeErrorPct: Double? = null
    private var highConfidence: Boolean? = null

    private var candidateGearId: String? = null
    private var candidateCount: Int = 0

    private val shifts = mutableListOf<GearShiftEvent>()
    private var nextShiftId = 1
    private val usageMsByGearId = mutableMapOf<String, Long>()
    private var lastPedalingMs: Long? = null

    private fun median(values: Collection<Double>): Double {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
    }

    fun updateConfig(nextDrivetrain: DrivetrainConfig, nextWheelCircumferenceMm: Int) {
        val norm = normalizeDrivetrain(nextDrivetrain)
        val same = norm.frontTeeth == drivetrain.frontTeeth && norm.rearTeeth == drivetrain.rearTeeth
        drivetrain = norm
        wheelCircumferenceMm = nextWheelCircumferenceMm.coerceAtLeast(300)
        gears = buildGearTable(drivetrain, wheelCircumferenceMm)
        gearById = gears.associateBy { it.id }

        if (!same) {
            currentGear = null
            candidateGearId = null
            candidateCount = 0
            ratioWindow.clear()
            observedRatio = null
            smoothedRatio = null
            relativeErrorPct = null
            highConfidence = null
            lastPedalingMs = null
        } else {
            currentGear = currentGear?.let { gearById[it.id] }
        }
    }

    fun resetRide(): GearTrackerSnapshot {
        status = GearEstimateStatus.STOPPED
        currentGear = null
        ratioWindow.clear()
        observedRatio = null
        smoothedRatio = null
        relativeErrorPct = null
        highConfidence = null
        candidateGearId = null
        candidateCount = 0
        shifts.clear()
        nextShiftId = 1
        usageMsByGearId.clear()
        lastPedalingMs = null
        return snapshot()
    }

    fun update(sample: GearSampleInput): GearTrackerSnapshot {
        if (sample.speedKmh < minSpeedKmh) {
            status = GearEstimateStatus.STOPPED
            ratioWindow.clear()
            candidateGearId = null
            candidateCount = 0
            lastPedalingMs = null
            return snapshot()
        }

        if (sample.crankRpm < minCadenceRpm || sample.wheelRpm <= 0f) {
            status = GearEstimateStatus.COASTING
            ratioWindow.clear()
            candidateGearId = null
            candidateCount = 0
            lastPedalingMs = null
            return snapshot()
        }

        val rawRatio = sample.wheelRpm.toDouble() / sample.crankRpm.toDouble()
        observedRatio = rawRatio
        ratioWindow.addLast(rawRatio)
        while (ratioWindow.size > windowSize) ratioWindow.removeFirst()
        val smoothed = median(ratioWindow)
        smoothedRatio = smoothed

        var bestGear: GearCombo? = null
        var bestScore = Double.POSITIVE_INFINITY
        var bestRelErr = Double.POSITIVE_INFINITY

        for (g in gears) {
            val relErr = abs(smoothed - g.ratio) / g.ratio
            val chainringBias = if (currentGear != null && g.frontIndex != currentGear!!.frontIndex) 0.015 else 0.0
            val score = relErr + chainringBias + g.crossChainPenalty
            if (score < bestScore) {
                bestScore = score
                bestGear = g
                bestRelErr = relErr
            }
        }

        if (bestGear == null || bestRelErr > maxRelativeError) {
            status = GearEstimateStatus.UNCERTAIN
            relativeErrorPct = if (bestRelErr.isFinite()) bestRelErr * 100.0 else null
            highConfidence = null
            candidateGearId = null
            candidateCount = 0
            lastPedalingMs = sample.timestampMs
            return snapshot()
        }

        relativeErrorPct = bestRelErr * 100.0
        val isHighConf = bestRelErr <= 0.06
        highConfidence = isHighConf

        val prevPedal = lastPedalingMs
        val activeGear = currentGear
        if (sample.isRecording && activeGear != null && prevPedal != null) {
            val dt = sample.timestampMs - prevPedal
            if (dt in 1L until 10_000L) {
                usageMsByGearId[activeGear.id] = (usageMsByGearId[activeGear.id] ?: 0L) + dt
            }
        }
        lastPedalingMs = sample.timestampMs

        if (activeGear == null) {
            if (candidateGearId == bestGear.id) {
                candidateCount += 1
            } else {
                candidateGearId = bestGear.id
                candidateCount = 1
            }

            if (candidateCount >= debounceCount) {
                currentGear = bestGear
                candidateGearId = null
                candidateCount = 0
                status = GearEstimateStatus.LOCKED
                shifts.add(
                    GearShiftEvent(
                        id = nextShiftId++,
                        timestampMs = sample.timestampMs,
                        rideElapsedMs = sample.rideElapsedMs,
                        distanceKm = sample.distanceKm,
                        fromGear = null,
                        toGear = bestGear,
                        direction = GearDirection.INITIAL,
                        shiftType = GearShiftType.INITIAL,
                        observedRatio = smoothed,
                        cadenceRpm = sample.crankRpm,
                        speedKmh = sample.speedKmh,
                        wheelRpm = sample.wheelRpm,
                        highConfidence = isHighConf,
                    )
                )
            } else {
                status = GearEstimateStatus.UNCERTAIN
            }
            return snapshot()
        }

        if (bestGear.id == activeGear.id) {
            candidateGearId = null
            candidateCount = 0
            status = GearEstimateStatus.LOCKED
            return snapshot()
        }

        if (candidateGearId == bestGear.id) {
            candidateCount += 1
        } else {
            candidateGearId = bestGear.id
            candidateCount = 1
        }

        if (candidateCount >= debounceCount) {
            val frontChanged = bestGear.frontIndex != activeGear.frontIndex
            val rearChanged = bestGear.rearIndex != activeGear.rearIndex
            val shiftType = when {
                frontChanged && rearChanged -> GearShiftType.BOTH
                frontChanged -> GearShiftType.FRONT
                else -> GearShiftType.REAR
            }
            val direction = if (bestGear.ratio > activeGear.ratio) GearDirection.UPSHIFT else GearDirection.DOWNSHIFT

            shifts.add(
                GearShiftEvent(
                    id = nextShiftId++,
                    timestampMs = sample.timestampMs,
                    rideElapsedMs = sample.rideElapsedMs,
                    distanceKm = sample.distanceKm,
                    fromGear = activeGear,
                    toGear = bestGear,
                    direction = direction,
                    shiftType = shiftType,
                    observedRatio = smoothed,
                    cadenceRpm = sample.crankRpm,
                    speedKmh = sample.speedKmh,
                    wheelRpm = sample.wheelRpm,
                    highConfidence = isHighConf,
                )
            )
            currentGear = bestGear
            candidateGearId = null
            candidateCount = 0
        }
        status = GearEstimateStatus.LOCKED
        return snapshot()
    }

    fun snapshot(): GearTrackerSnapshot {
        var upshifts = 0
        var downshifts = 0
        var frontSwaps = 0
        var rearSwaps = 0
        var bothSwaps = 0

        for (s in shifts) {
            if (s.direction == GearDirection.INITIAL) continue
            if (s.direction == GearDirection.UPSHIFT) upshifts += 1 else downshifts += 1
            when (s.shiftType) {
                GearShiftType.FRONT -> frontSwaps += 1
                GearShiftType.REAR -> rearSwaps += 1
                GearShiftType.BOTH -> bothSwaps += 1
                GearShiftType.INITIAL -> Unit
            }
        }

        val totalTrackedMs = usageMsByGearId.values.sum()
        val usage = usageMsByGearId.entries
            .mapNotNull { (id, ms) ->
                val gear = gearById[id] ?: return@mapNotNull null
                if (ms <= 0L) return@mapNotNull null
                val pct = if (totalTrackedMs > 0L) ((ms.toDouble() / totalTrackedMs) * 100.0).toFloat() else 0f
                GearUsageEntry(gear = gear, timeMs = ms, sharePct = pct)
            }
            .sortedByDescending { it.timeMs }

        return GearTrackerSnapshot(
            status = status,
            currentGear = currentGear,
            observedRatio = observedRatio,
            smoothedRatio = smoothedRatio,
            relativeErrorPct = relativeErrorPct,
            highConfidence = highConfidence,
            shifts = shifts.toList(),
            totalSwaps = upshifts + downshifts,
            upshifts = upshifts,
            downshifts = downshifts,
            frontSwaps = frontSwaps,
            rearSwaps = rearSwaps,
            bothSwaps = bothSwaps,
            gearUsage = usage,
            mostUsedGear = usage.firstOrNull()?.gear,
        )
    }
}

data class SimulatedGearedRideStep(
    val label: String,
    val targetGear: String,
    val crankRpm: Float,
    val speedKmh: Float,
)

val SIMULATED_GEARED_RIDE_STEPS: List<SimulatedGearedRideStep> = listOf(
    SimulatedGearedRideStep("Warmup 34×25", "34×25", 72f, 12.6f),
    SimulatedGearedRideStep("Warmup 34×25", "34×25", 75f, 13.1f),
    SimulatedGearedRideStep("Warmup 34×25", "34×25", 78f, 13.6f),
    SimulatedGearedRideStep("Rear upshift → 34×20", "34×20", 80f, 17.4f),
    SimulatedGearedRideStep("Cruising 34×20", "34×20", 82f, 17.9f),
    SimulatedGearedRideStep("Cruising 34×20", "34×20", 84f, 18.3f),
    SimulatedGearedRideStep("Front shift → 50×20", "50×20", 78f, 25.0f),
    SimulatedGearedRideStep("Tempo 50×20", "50×20", 80f, 25.6f),
    SimulatedGearedRideStep("Tempo 50×20", "50×20", 83f, 26.6f),
    SimulatedGearedRideStep("Rear upshift → 50×16", "50×16", 82f, 32.8f),
    SimulatedGearedRideStep("Fast flat 50×16", "50×16", 85f, 34.0f),
    SimulatedGearedRideStep("Fast flat 50×16", "50×16", 86f, 34.4f),
    SimulatedGearedRideStep("Coasting (no shift!)", "coasting", 0f, 31.5f),
    SimulatedGearedRideStep("Coasting (no shift!)", "coasting", 0f, 29.0f),
    SimulatedGearedRideStep("Coasting (no shift!)", "coasting", 0f, 27.2f),
    SimulatedGearedRideStep("Resume downshift → 50×18", "50×18", 78f, 27.8f),
    SimulatedGearedRideStep("Steady 50×18", "50×18", 80f, 28.5f),
    SimulatedGearedRideStep("Steady 50×18", "50×18", 81f, 28.8f),
)
