package com.trasbd.qardiobridge.scale

import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime

/**
 * One weigh-in from the QardioBase X.
 *
 * [readings] holds everything except the weight, under the names the server uses, such as
 * "body_fat_percent". A reading that was not measured is left out. Keeping them all in a map means
 * that nothing the scale sends is lost, even readings the app does not show.
 */
data class WeighIn(
    // CHANGED: this comment said that the ID can be used to find duplicates. Nothing in the app uses it
    // now, because HealthConnectService makes its own IDs from the time.
    val id: String, // Always the same for the same weigh-in
    val time: Instant,
    val weightKg: Double,
    val readings: Map<String, Double>
)

/** The weigh-ins in a reply from the server. The format is described in wifiServer/PROTOCOL.md. */
// CHANGED: nextAfter is gone, because the server no longer uses positions. plus() and toJson() are
// gone too. They were only used to combine and save the weigh-ins on the phone.
data class WeighIns(val list: List<WeighIn>) {

    /** The newest by time. The last one received can be older, if the scale uploaded it late. */
    val latest: WeighIn? get() = list.maxByOrNull { it.time }

    companion object {
        private val NOT_READINGS = setOf("id", "time_utc", "weight_kg")

        /** Throws JSONException or DateTimeParseException if [text] is not in the expected format. */
        fun parse(text: String): WeighIns {
            // CHANGED: also read "next_after", which the server no longer sends.
            val items = JSONObject(text).getJSONArray("weigh_ins")
            return WeighIns(List(items.length()) { parseOne(items.getJSONObject(it)) })
        }

        private fun parseOne(item: JSONObject): WeighIn {
            val readings = mutableMapOf<String, Double>()
            for (name in item.keys()) {
                // "as? Number" gives null for anything that is not a number, such as JSON's null,
                // which means "not measured"
                val value = item.get(name) as? Number
                if (name !in NOT_READINGS && value != null) readings[name] = value.toDouble()
            }
            return WeighIn(
                item.getString("id"),
                OffsetDateTime.parse(item.getString("time_utc")).toInstant(),
                item.getDouble("weight_kg"),
                readings
            )
        }
    }
}
