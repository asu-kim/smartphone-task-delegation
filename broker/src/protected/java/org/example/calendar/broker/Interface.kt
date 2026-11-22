package org.example.calendar.broker
import android.content.Context
import org.json.JSONObject

object Interface {
    fun mode(context: Context) = "slot"
    fun ttl(context: Context) = 600000L
    fun payload(mode: String, order: List<String>, calendar: StudyCalendar): String {
        require(mode == "slot")
        return JSONObject().put("slot",Slots.first(calendar.scan(),order)).toString()
    }
}
