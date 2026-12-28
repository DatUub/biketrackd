package com.biketrackd.app

import com.biketrackd.app.ble.CscParser
import com.biketrackd.app.ble.CscSensorMode
import com.biketrackd.app.ble.CscTelemetryTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CscParserTest {

    private val capturedSpdPackets = listOf(
        0L to "01 76 00 00 00 9a 71",
        1036L to "01 77 00 00 00 97 74",
        2026L to "01 77 00 00 00 97 74",
        3017L to "01 77 00 00 00 97 74",
        4007L to "01 79 00 00 00 5a 7d",
        4996L to "01 79 00 00 00 5a 7d",
        6031L to "01 7a 00 00 00 a1 82",
        7021L to "01 7b 00 00 00 b0 88",
        8012L to "01 7b 00 00 00 b0 88",
        9001L to "01 7b 00 00 00 b0 88",
    )

    @Test
    fun decodesCscFeature0x0007() {
        val feat = CscParser.decodeCscFeature(CscParser.hexToBytes("07 00"))
        assertNotNull(feat)
        assertEquals("0x0007", feat!!.rawHex)
        assertTrue(feat.wheelRevSupported)
        assertTrue(feat.crankRevSupported)
        assertTrue(feat.multipleSensorLocationsSupported)
    }

    @Test
    fun decodesMeiLanReversedMac() {
        val raw = CscParser.hexToBytes("38 f0 ec f6 14 d3 5f 02 70 77")
        assertEquals("D3:14:F6:EC:F0:38", CscParser.decodeCyclamiManufacturerMac(raw))
    }

    @Test
    fun rejectsTruncatedPackets() {
        assertNull(CscParser.parseMeasurement(byteArrayOf()))
        assertNull(CscParser.parseMeasurement(byteArrayOf(0x01, 0x01, 0x02)))
        assertNull(CscParser.parseMeasurement(byteArrayOf(0x02, 0x01, 0x02)))
    }

    @Test
    fun replaysAll10CapturedCyclamiSpdPackets() {
        val tracker = CscTelemetryTracker(wheelCircumferenceMm = 2136, staleZeroSeconds = 3)
        val snaps = capturedSpdPackets.map { (t, hex) -> tracker.ingest(CscParser.hexToBytes(hex), t) }

        assertEquals(CscSensorMode.SPEED, snaps[0].mode)
        assertEquals(118L, snaps[0].totalWheelRevs)
        assertEquals(119L, snaps[1].totalWheelRevs)
        assertEquals(80.31f, snaps[1].wheelRpm, 0.2f)
        assertEquals(54.78f, snaps[4].wheelRpm, 0.2f)
        assertEquals(45.48f, snaps[6].wheelRpm, 0.2f)
        assertEquals(39.61f, snaps[7].wheelRpm, 0.2f)
        assertEquals(5L, snaps[9].tripWheelRevs)
        assertEquals(0.01068f, snaps[9].tripDistanceKm, 0.0001f)

        val stopped = tracker.tick(10_500L)
        assertEquals(0f, stopped.speedKmh, 0.001f)
        assertEquals(0f, stopped.wheelRpm, 0.001f)
    }

    @Test
    fun handles16BitRolloverAndCadenceMode() {
        val tracker = CscTelemetryTracker(wheelCircumferenceMm = 2136, staleZeroSeconds = 3)
        tracker.ingest(CscParser.hexToBytes("01 0a 00 00 00 e8 fd"), 0L)
        val snap = tracker.ingest(CscParser.hexToBytes("01 0b 00 00 00 f4 01"), 1012L)
        assertEquals(((1.0 / (1036.0 / 1024.0)) * 60.0).toFloat(), snap.wheelRpm, 0.1f)

        val cad = CscTelemetryTracker(staleZeroSeconds = 3)
        cad.ingest(CscParser.encodeCrankPacket(10, 1000), 0L)
        val c1 = cad.ingest(CscParser.encodeCrankPacket(11, 1768), 750L)
        assertEquals(CscSensorMode.CADENCE, c1.mode)
        assertEquals(80.0f, c1.cadenceRpm, 0.1f)
    }
}
