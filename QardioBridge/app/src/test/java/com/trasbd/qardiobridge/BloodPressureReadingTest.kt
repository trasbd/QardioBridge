package com.trasbd.qardiobridge

import com.trasbd.qardiobridge.ble.BloodPressureReading
import com.trasbd.qardiobridge.ble.CuffFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// These messages were made up from the byte table in README.md, except where a test says otherwise.
class BloodPressureReadingTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun finalReading() {
        val reading = BloodPressureReading.parse(bytes(0x14, 120, 0, 80, 0, 93, 0, 65, 0))
        assertEquals(BloodPressureReading(120, 80, 65, isFinal = true, mean = 93), reading)
        assertNull(reading!!.failure)
        assertFalse(reading.isFailed)
    }

    @Test
    fun readingWhileMeasuring() {
        val reading = BloodPressureReading.parse(bytes(0x04, 95, 0, 0, 0, 0, 0, 0, 0))!!
        assertFalse(reading.isFinal)
        assertFalse(reading.isFailed)
    }

    // Above 127 a Kotlin byte is negative, so this checks the conversion.
    @Test
    fun highPressureStaysPositive() {
        assertEquals(180, BloodPressureReading.parse(bytes(0x14, 180, 0, 110, 0, 0, 0, 70, 0))!!.systolic)
    }

    @Test
    fun failedReading() {
        assertTrue(BloodPressureReading.parse(bytes(0x14, 255, 7, 255, 7, 255, 7, 0, 0))!!.isFailed)
    }

    // Recorded from a real QardioARM on 2026-12-26.
    @Test
    fun lowBattery() {
        val reading = BloodPressureReading.parse(bytes(0x04, 0xFF, 0x07, 0xEE, 0, 1, 0, 0, 0))!!
        assertEquals(CuffFailure.LOW_BATTERY, reading.failure)
    }

    // Also recorded: the last message before a failure, 20 mmHg while inflating.
    @Test
    fun inflatingIsNotAFailure() {
        val reading = BloodPressureReading.parse(bytes(0x00, 0x14, 0, 0, 0, 0, 0))!!
        assertEquals(20, reading.systolic)
        assertNull(reading.failure)
    }

    // This error uses the pulse field, which the earlier rule did not recognise.
    @Test
    fun errorInPulseField() {
        val reading = BloodPressureReading.parse(bytes(0x04, 0xFF, 0x07, 0, 0, 0, 0, 2, 0))!!
        assertEquals(CuffFailure.OTHER, reading.failure)
    }

    @Test
    fun highPressureIsNotAFailure() {
        assertFalse(BloodPressureReading.parse(bytes(0x00, 252, 0, 0, 0, 0, 0))!!.isFailed)
    }

    @Test
    fun tooShort() {
        assertNull(BloodPressureReading.parse(bytes(0x14, 120)))
    }
}
