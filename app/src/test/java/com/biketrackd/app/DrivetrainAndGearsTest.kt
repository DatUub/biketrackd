package com.biketrackd.app

import com.biketrackd.app.ble.CscParser
import com.biketrackd.app.ble.CscTelemetryTracker
import com.biketrackd.app.cycling.DRIVETRAIN_PRESETS
import com.biketrackd.app.cycling.DrivetrainConfig
import com.biketrackd.app.cycling.GearEstimateStatus
import com.biketrackd.app.cycling.GearSampleInput
import com.biketrackd.app.cycling.GearShiftTracker
import com.biketrackd.app.cycling.SIMULATED_GEARED_RIDE_STEPS
import com.biketrackd.app.cycling.buildGearTable
import com.biketrackd.app.cycling.normalizeDrivetrain
import com.biketrackd.app.cycling.parseTeethInput
import com.biketrackd.app.cycling.wheelRpmFromSpeedKmh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivetrainAndGearsTest {

    private val compact = DRIVETRAIN_PRESETS.first()
    private val circMm = 2136

    private fun sampleFor(front: Int, rear: Int, crankRpm: Float, tsMs: Long): GearSampleInput {
        val wheelRpm = crankRpm * (front.toFloat() / rear.toFloat())
        val speedKmh = (wheelRpm / 60f) * (circMm / 1000f) * 3.6f
        return GearSampleInput(
            wheelRpm = wheelRpm,
            crankRpm = crankRpm,
            speedKmh = speedKmh,
            timestampMs = tsMs,
            rideElapsedMs = tsMs,
            distanceKm = (tsMs / 1000f) * 0.006f,
            isRecording = true,
        )
    }

    @Test
    fun calculatesWheelRpmFromGpsSpeed() {
        assertEquals(156.055f, wheelRpmFromSpeedKmh(20f, 2136), 0.1f)
        assertEquals(0f, wheelRpmFromSpeedKmh(0f, 2136), 0.001f)
    }

    @Test
    fun parsesAndNormalizesDrivetrain() {
        assertEquals(listOf(50, 34), parseTeethInput("50/34, 50, 2, 99, xyz"))
        val norm = normalizeDrivetrain(DrivetrainConfig("Test", listOf(50, 34), listOf(11, 25, 32)))
        assertEquals(listOf(34, 50), norm.frontTeeth)
        assertEquals(listOf(32, 25, 11), norm.rearTeeth)

        val table = buildGearTable(norm, circMm)
        assertEquals("34×32", table.first().label)
        assertEquals("1-1", table.first().positionLabel)
        assertEquals("50×11", table.last().label)
        assertEquals("2-3", table.last().positionLabel)
    }

    @Test
    fun tracksShiftsIgnoresCoastingAndRejectsSingleSpike() {
        val tracker = GearShiftTracker(compact, circMm)
        tracker.update(sampleFor(34, 25, 75f, 1000L))
        var snap = tracker.update(sampleFor(34, 25, 78f, 2000L))
        assertEquals(GearEstimateStatus.LOCKED, snap.status)
        assertEquals("34×25", snap.currentGear?.label)

        // Single noisy spike must not trigger swap
        tracker.update(sampleFor(50, 11, 80f, 3000L))
        snap = tracker.update(sampleFor(34, 25, 80f, 4000L))
        assertEquals("34×25", snap.currentGear?.label)
        assertEquals(0, snap.totalSwaps)

        // Rear upshift to 34×20
        tracker.update(sampleFor(34, 20, 80f, 5000L))
        tracker.update(sampleFor(34, 20, 82f, 6000L))
        snap = tracker.update(sampleFor(34, 20, 82f, 6500L))
        assertEquals("34×20", snap.currentGear?.label)
        assertEquals(1, snap.totalSwaps)
        assertEquals(1, snap.upshifts)
        assertEquals(1, snap.rearSwaps)

        // Coasting preserves gear with zero false shifts
        snap = tracker.update(
            GearSampleInput(220f, 0f, 28f, 7500L, 7500L, 0.05f, true)
        )
        assertEquals(GearEstimateStatus.COASTING, snap.status)
        assertEquals("34×20", snap.currentGear?.label)
        assertEquals(1, snap.totalSwaps)
    }

    @Test
    fun runsSimulatedGearedRideEndToEnd() {
        val csc = CscTelemetryTracker(circMm, 3)
        val gear = GearShiftTracker(compact, circMm)

        var cumRevs = 10
        var ticks = 1024
        csc.ingest(CscParser.encodeCrankPacket(cumRevs, ticks), 0L)

        var lastSnap = gear.snapshot()
        var sawCoasting = false
        SIMULATED_GEARED_RIDE_STEPS.forEachIndexed { idx, step ->
            val ts = (idx + 1) * 1000L
            if (step.crankRpm > 0f) {
                cumRevs = (cumRevs + 1) and 0xffff
                ticks = (ticks + ((60f / step.crankRpm) * 1024f).toInt()) and 0xffff
            }
            val cSnap = csc.ingest(CscParser.encodeCrankPacket(cumRevs, ticks), ts)
            lastSnap = gear.update(
                GearSampleInput(
                    wheelRpm = wheelRpmFromSpeedKmh(step.speedKmh, circMm),
                    crankRpm = cSnap.cadenceRpm,
                    speedKmh = step.speedKmh,
                    timestampMs = ts,
                    rideElapsedMs = cSnap.elapsedMs,
                    distanceKm = 0.1f,
                    isRecording = true,
                )
            )
            if (step.targetGear == "coasting" && lastSnap.status == GearEstimateStatus.COASTING) {
                sawCoasting = true
            }
        }

        assertTrue(sawCoasting)
        assertTrue(lastSnap.totalSwaps >= 4)
        assertTrue(lastSnap.frontSwaps >= 1)
        assertTrue(lastSnap.rearSwaps >= 2)
        assertEquals("50×18", lastSnap.currentGear?.label)
    }
}
