package com.trasbd.qardiobridge.scale

import org.json.JSONArray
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
    val id: String, // Always the same for the same weigh-in, so it can be used to find duplicates
    val time: Instant,
    val weightKg: Double,
    val readings: Map<String, Double>
)

/**
 * A list of weigh-ins, and the position to ask the server from next time.
 *
 * The server's reply and the file on the phone use the same JSON, so [parse] reads both. The format
 * is described in wifiServer/PROTOCOL.md.
 */
data class WeighIns(val list: List<WeighIn> = emptyList(), val nextAfter: Int = 0) {

    /** The newest by time. The last one received can be older, if the scale uploaded it late. */
    val latest: WeighIn? get() = list.maxByOrNull { it.time }

    /** Adds a reply from the server. A weigh-in that is already here is replaced, not repeated. */
    operator fun plus(reply: WeighIns) = WeighIns(
        // associateBy makes a map from ID to weigh-in, and a map can hold each ID only once
        (list + reply.list).associateBy { it.id }.values.toList(),
        reply.nextAfter
    )

    fun toJson(): String {
        val items = list.map { weighIn ->
            JSONObject(weighIn.readings)
                .put("id", weighIn.id)
                .put("time_utc", weighIn.time.toString())
                .put("weight_kg", weighIn.weightKg)
        }
        return JSONObject().put("weigh_ins", JSONArray(items)).put("next_after", nextAfter).toString()
    }

    companion object {
        private val NOT_READINGS = setOf("id", "time_utc", "weight_kg")

        /** Throws JSONException or DateTimeParseException if [text] is not in the expected format. */
        fun parse(text: String): WeighIns {
            val reply = JSONObject(text)
            val items = reply.getJSONArray("weigh_ins")
            return WeighIns(
                List(items.length()) { parseOne(items.getJSONObject(it)) },
                reply.getInt("next_after")
            )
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
