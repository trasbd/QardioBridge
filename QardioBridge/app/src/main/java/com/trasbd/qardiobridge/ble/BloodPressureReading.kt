package com.trasbd.qardiobridge.ble

/**
 * One measurement message from the cuff. It sends many while measuring, then a final one.
 *
 * This decoding came from QardioViewModel. It is on its own so it can be tested without a phone or
 * a cuff.
 */
data class BloodPressureReading(
    val systolic: Int,
    val diastolic: Int,
    val pulse: Int,
    val isFinal: Boolean,
    /** Average pressure. In a failure message this holds part of the error code instead. */
    val mean: Int = 0
) {
    /**
     * A failed measurement has 2047 (FF 07) as its systolic value. The limit of 1000 is the one in
     * the Qardio app. The earlier rule, a pulse of 0 with a systolic value of 250 or more, missed
     * the errors that use the pulse field and would have mistaken a real 250 mmHg for a failure.
     */
    val isFailed get() = systolic > 1000

    /**
     * Why the measurement failed, or null if it did not. The cuff puts the reason in the diastolic,
     * mean and pulse fields. The combinations were taken from the Qardio app. Only LOW_BATTERY has
     * been received from a real cuff.
     */
    val failure: CuffFailure?
        get() {
            if (!isFailed) return null
            // Triple groups three values, so that all of them can be compared at once.
            return when (Triple(diastolic, mean, pulse)) {
                Triple(238, 1, 0) -> CuffFailure.LOW_BATTERY
                Triple(1, 3, 0), Triple(2, 6, 0) -> CuffFailure.CUFF_POSITION
                Triple(1, 5, 0) -> CuffFailure.OVER_PRESSURE
                Triple(2, 8, 0) -> CuffFailure.UNRELIABLE
                // The Qardio app only shows a general message for the remaining codes
                else -> CuffFailure.OTHER
            }
        }

    companion object {
        private const val FINAL_FLAG = 0x10

        /**
         * Byte 0 is flags. Two-byte values follow, low byte first: systolic at 1, diastolic at 3,
         * mean at 5 and pulse at 7. Both bytes are needed to recognise 2047, the failure value.
         * Returns null if the message is too short to hold a blood pressure. The pulse is missing
         * while measuring and becomes 0.
         */
        fun parse(data: ByteArray): BloodPressureReading? {
            if (data.size < 4) return null
            // Kotlin bytes go from -128 to 127. "and 0xFF" turns them into 0 to 255.
            fun byteAt(index: Int) = (data.getOrNull(index)?.toInt() ?: 0) and 0xFF
            // "shl 8" moves the high byte up by 8 bits, which multiplies it by 256.
            fun valueAt(index: Int) = byteAt(index) or (byteAt(index + 1) shl 8)
            return BloodPressureReading(
                systolic = valueAt(1),
                diastolic = valueAt(3),
                mean = valueAt(5),
                pulse = valueAt(7),
                isFinal = byteAt(0) and FINAL_FLAG != 0
            )
        }
    }
}

/** The reasons for a failed measurement, with the text shown on the screen. */
enum class CuffFailure(val message: String) {
    LOW_BATTERY("Cuff battery too low. Replace the AAA batteries"),
    CUFF_POSITION("Could not measure. Reposition the cuff and keep the arm still"),
    OVER_PRESSURE("Too much pressure in the cuff. Try again"),
    UNRELIABLE("The measurement was unreliable. Try again"),
    OTHER("Measurement failed. Try again")
}
