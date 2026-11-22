package org.example.calendar.broker

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.example.calendar.Apps
import org.json.JSONObject
import java.util.UUID

class Tasks private constructor(private val ctx: Context) : SQLiteOpenHelper(ctx,"approvals.db",null,2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE tasks(id TEXT PRIMARY KEY, recipient TEXT NOT NULL, slots TEXT NOT NULL, expiry INTEGER NOT NULL, mode TEXT NOT NULL, state TEXT NOT NULL)")
        db.execSQL("CREATE TABLE tickets(token TEXT PRIMARY KEY, task TEXT NOT NULL, entity TEXT NOT NULL, key_id TEXT NOT NULL, issued INTEGER NOT NULL)")
        onUpgrade(db,1,2)
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        require(old == 1 && new == 2)
        db.execSQL("ALTER TABLE tasks ADD COLUMN operation TEXT NOT NULL DEFAULT 'first_available'")
        db.execSQL("ALTER TABLE tasks ADD COLUMN email TEXT")
        db.execSQL("ALTER TABLE tasks ADD COLUMN instant TEXT")
        db.execSQL("CREATE TABLE drafts(task TEXT PRIMARY KEY REFERENCES tasks(id), email TEXT NOT NULL, instant TEXT NOT NULL)")
    }
    private fun <T> transaction(action: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = action(db)
            db.setTransactionSuccessful()
            return result
        } finally { db.endTransaction() }
    }
    fun approve(recipient: String, operation: String, expiry: Long, mode: String, email: String?): String = transaction { db ->
        require(recipient in listOf("cal.helper","cal.office"))
        require(operation == "first_available" || operation == "prepare_invitation" && recipient == "cal.office")
        require(expiry > System.currentTimeMillis())
        require((operation == "prepare_invitation") == !email.isNullOrBlank())
        val id = UUID.randomUUID().toString()
        val instant = if (email != null) OFFICE_TIME else null
        db.execSQL("INSERT INTO tasks(id,recipient,slots,expiry,mode,state,operation,email,instant) VALUES(?,?,?,?,?,'approved',?,?,?)",
            arrayOf(id,recipient,Apps.SLOTS,expiry,mode,operation,email,instant))
        id
    }
    fun activeUntil(recipient: String): Long = readableDatabase.rawQuery(
        "SELECT COALESCE(MAX(expiry),0) FROM tasks WHERE recipient=? AND state='approved' AND expiry>?",
        arrayOf(recipient,System.currentTimeMillis().toString())).use { it.moveToFirst(); it.getLong(0) }
    fun status(task: String) = readableDatabase.rawQuery("SELECT state,expiry FROM tasks WHERE id=?",arrayOf(task)).use {
        if (!it.moveToFirst()) "unknown" else if (it.getString(0)=="approved" && it.getLong(1)<=System.currentTimeMillis()) "expired" else it.getString(0)
    }
    fun cancel(task: String): String {
        Interface.beforeCancel(task)
        return transaction { db ->
        db.execSQL("UPDATE tasks SET state='canceled' WHERE id=? AND state='approved' AND expiry>?",arrayOf(task,System.currentTimeMillis()))
        status(task)
        }
    }
    fun ticket(task: String, entity: String, key: String): String = transaction { db ->
        val now = System.currentTimeMillis()
        db.execSQL("DELETE FROM tickets WHERE issued<?",arrayOf(now-30000))
        val token = UUID.randomUUID().toString()
        db.execSQL("INSERT INTO tickets VALUES(?,?,?,?,?)",arrayOf(token,task,entity,key,now))
        token
    }
    private fun denied(reason: String) = JSONObject().put("denied",reason).toString()
    fun release(entity: String, key: String, task: String, ticket: String, order: String, operation: String, phase: String): String {
        Interface.received(ctx,entity,key,task,operation,phase)
        Interface.beforeRequest(task)
        return transaction { db ->
            if (ticket.isNotEmpty()) {
                val bound = db.delete("tickets","token=? AND task=? AND entity=? AND key_id=? AND issued>=?",
                    arrayOf(ticket,task,entity,key,(System.currentTimeMillis()-30000).toString()))
                if (bound != 1) return@transaction denied("binding")
            } else if (entity !in listOf("cal.office","cal.visitor")) return@transaction denied("binding")
            if (operation == "list_grants" && ticket.isEmpty()) {
                val offers = org.json.JSONArray()
                db.rawQuery("SELECT id,operation FROM tasks WHERE recipient=? AND state='approved' AND expiry>? ORDER BY rowid",
                    arrayOf(entity,System.currentTimeMillis().toString())).use { rows ->
                    while (rows.moveToNext()) offers.put(JSONObject().put("task",rows.getString(0)).put("operation",rows.getString(1)))
                }
                return@transaction JSONObject().put("offers",offers).toString()
            }
            db.rawQuery("SELECT recipient,slots,expiry,mode,state,operation,email,instant FROM tasks WHERE id=?", arrayOf(task)).use { row ->
                if (!row.moveToFirst()) return@transaction denied("unknown")
                if (row.getString(0)!=entity) return@transaction denied("recipient")
                if (row.getString(5)!=operation) return@transaction denied("operation")
                if (order.isNotEmpty() && order!=row.getString(1)) return@transaction denied("order")
                if (row.getString(4)!="approved") return@transaction denied(row.getString(4))
                val expiry = row.getLong(2)
                if (expiry<=System.currentTimeMillis()) return@transaction denied("expired")
                val mode = row.getString(3)
                if (phase == "preview") return@transaction Interface.preview(operation,mode,row.getString(6))
                val isDraft = operation=="prepare_invitation"
                val reply = if (isDraft) """{"draft":"prepared"}""" else
                    Interface.payload(mode,row.getString(1).split(','),StudyCalendar(ctx,entity=="cal.office"))
                if (expiry<=System.currentTimeMillis()) return@transaction denied("expired")
                if (isDraft) db.execSQL("INSERT INTO drafts(task,email,instant) VALUES(?,?,?)",arrayOf(task,row.getString(6),row.getString(7)))
                db.execSQL("UPDATE tasks SET state='used' WHERE id=?",arrayOf(task))
                reply
            }
        }
    }
    companion object {
        const val OFFICE_TIME = "2027-04-12T11:00:00Z"
        private var instance: Tasks? = null
        @Synchronized fun get(ctx: Context) = instance ?: Tasks(ctx.applicationContext).also { instance=it }
    }
}
