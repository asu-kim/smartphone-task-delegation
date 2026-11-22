package org.example.calendar.broker
import android.content.Context
import org.json.JSONObject

object Interface {
    fun completed(ctx: Context, entity: String, key: String, task: String, operation: String, phase: String, wire: String) {}
    fun received(ctx: Context, entity: String, key: String, task: String, operation: String, phase: String) {}
    fun beforeRequest(task: String) {}
    fun beforeCancel(task: String) {}
    fun preview(operation: String, mode: String, email: String?) = """{"denied":"operation"}"""
    fun mode(context: Context) = "slot"
    fun ttl(context: Context) = 600000L
    fun payload(mode: String, order: List<String>, calendar: StudyCalendar): String {
        require(mode == "slot")
        return JSONObject().put("slot",Slots.first(calendar.scan(),order)).toString()
    }
}
