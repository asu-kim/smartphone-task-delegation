package org.example.calendar.broker

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.provider.CalendarContract as C
import android.provider.CalendarContract.Calendars as Calendars
import android.provider.CalendarContract.Events as Events
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.Base64

data class CalendarView(val busy: List<Boolean>, val rows: JSONArray)
object Slots {
    val ids = listOf("10:00", "11:00", "14:00")
    val starts = ids.map { Instant.parse("2027-03-15T${it}:00Z").toEpochMilli() }
    const val HALF_HOUR = 1_800_000L
    fun first(busy: List<Boolean>, order: List<String>) = order.firstOrNull { !busy[ids.indexOf(it)] } ?: "none"
}

class StudyCalendar(context: Context) {
    private val resolver = context.contentResolver
    private val account = "calendar-delegation-fixture"
    private val syncUri = Calendars.CONTENT_URI.buildUpon()
        .appendQueryParameter(C.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME, account)
        .appendQueryParameter(Calendars.ACCOUNT_TYPE, C.ACCOUNT_TYPE_LOCAL).build()
    private fun calendarId(): Long? = resolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID),
        "account_name=? AND account_type=? AND name=?", arrayOf(account, C.ACCOUNT_TYPE_LOCAL, account), null)!!.use {
        if (it.moveToFirst()) it.getLong(0) else null
    }

    fun seed(mask: Int): List<Boolean> {
        require(mask in 0..7)
        val id = calendarId() ?: ContentUris.parseId(checkNotNull(resolver.insert(syncUri, ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, account); put(Calendars.ACCOUNT_TYPE, C.ACCOUNT_TYPE_LOCAL)
            put(Calendars.NAME, account); put(Calendars.CALENDAR_DISPLAY_NAME, "Scheduling study")
            put(Calendars.OWNER_ACCOUNT, account); put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.VISIBLE, 1); put(Calendars.SYNC_EVENTS, 1); put(Calendars.CALENDAR_TIME_ZONE, "UTC")
        })))
        Slots.starts.forEachIndexed { index, start ->
            val title = listOf("Lab inventory", "Parcel collection", "Room inspection")[index]
            val busy = mask and (4 shr index) != 0
            val time = start + if (busy) 0 else 7 * 86400000L
            val row = ContentValues().apply {
                put(Events.CALENDAR_ID, id); put(Events.TITLE, title)
                put(Events.EVENT_LOCATION, "Room ${index+1}"); put(Events.DESCRIPTION, "Synthetic fixture")
                put(Events.DTSTART, time); put(Events.DTEND, time+Slots.HALF_HOUR)
                put(Events.EVENT_TIMEZONE, "UTC"); put(Events.AVAILABILITY, Events.AVAILABILITY_BUSY)
            }
            val existing = resolver.query(Events.CONTENT_URI, arrayOf(Events._ID),
                "calendar_id=? AND title=? AND deleted=0", arrayOf(id.toString(),title), null)!!.use {
                if (it.moveToFirst()) it.getLong(0) else null
            }
            if (existing == null) checkNotNull(resolver.insert(Events.CONTENT_URI,row))
            else check(resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, existing),row,null,null)==1)
        }
        val actual = snapshot(false).busy
        check(actual == Slots.ids.indices.map { mask and (4 shr it) != 0 }) { "Calendar fixture verification failed" }
        return actual
    }

    fun snapshot(full: Boolean): CalendarView {
        val id = checkNotNull(calendarId()) { "Open the broker and seed its synthetic calendar" }
        val rows = JSONArray()
        val busy = Slots.starts.map { start ->
            resolver.query(Events.CONTENT_URI, if (full) null else arrayOf(Events._ID),
                "calendar_id=? AND deleted=0 AND availability=? AND dtstart<? AND dtend>?",
                arrayOf(id.toString(), Events.AVAILABILITY_BUSY.toString(), (start+Slots.HALF_HOUR).toString(),start.toString()),
                "dtstart ASC, _id ASC")!!.use { cursor ->
                val found = cursor.count > 0
                if (full) while (cursor.moveToNext()) {
                    val row = JSONObject()
                    cursor.columnNames.forEachIndexed { i, name -> row.put(name, when (cursor.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                        Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                        Cursor.FIELD_TYPE_BLOB -> Base64.getEncoder().encodeToString(cursor.getBlob(i))
                        else -> cursor.getString(i)
                    }) }
                    rows.put(row)
                }
                found
            }
        }
        return CalendarView(busy, rows)
    }
}
