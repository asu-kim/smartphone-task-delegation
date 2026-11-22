package org.example.calendar.broker
import android.content.Context
import android.database.Cursor
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

object Interface {
    fun mode(context: Context) = context.getSharedPreferences("fixture",0).getString("mode","slot")!!
    fun ttl(context: Context) = context.getSharedPreferences("fixture",0).getLong("ttl",600000L)
    fun payload(mode: String, order: List<String>, calendar: StudyCalendar): String {
        val rows=JSONArray()
        val busy=if(mode=="events") calendar.scan(null) { cursor ->
            val row=JSONObject()
            cursor.columnNames.forEachIndexed { i, name -> row.put(name,when(cursor.getType(i)) {
                Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                Cursor.FIELD_TYPE_BLOB -> Base64.getEncoder().encodeToString(cursor.getBlob(i))
                else -> cursor.getString(i)
            }) }
            rows.put(row)
        } else calendar.scan()
        val reply=JSONObject().put("slot",Slots.first(busy,order))
        when(mode) {
            "events" -> reply.put("events",rows)
            "busy" -> reply.put("busy",JSONArray(busy))
            "slot" -> Unit
            else -> error("Unknown interface")
        }
        return reply.toString()
    }
}
