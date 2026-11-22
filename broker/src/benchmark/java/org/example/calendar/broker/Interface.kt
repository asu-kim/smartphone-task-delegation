package org.example.calendar.broker
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object Interface {
    fun mode(context: Context) = context.getSharedPreferences("fixture",0).getString("mode","slot")!!
    fun ttl(context: Context) = context.getSharedPreferences("fixture",0).getLong("ttl",600000L)
    fun payload(mode: String, slot: String, view: CalendarView): String {
        val reply = JSONObject().put("slot",slot)
        when (mode) {
            "events" -> reply.put("events",view.rows)
            "busy" -> reply.put("busy",JSONArray(view.busy))
            "slot" -> Unit
            else -> error("Unknown interface")
        }
        return reply.toString()
    }
}
