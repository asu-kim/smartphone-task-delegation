package org.example.calendar.broker

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.example.calendar.Apps
import org.json.JSONObject
import java.util.UUID

class Tasks private constructor(private val ctx: Context) : SQLiteOpenHelper(ctx,"approvals.db",null,1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE tasks(id TEXT PRIMARY KEY, recipient TEXT NOT NULL, slots TEXT NOT NULL, expiry INTEGER NOT NULL, mode TEXT NOT NULL, state TEXT NOT NULL)")
        db.execSQL("CREATE TABLE tickets(token TEXT PRIMARY KEY, task TEXT NOT NULL, entity TEXT NOT NULL, key_id TEXT NOT NULL, issued INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = error("Unknown schema")
    private fun <T> transaction(action: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try { val result=action(db); db.setTransactionSuccessful(); return result } finally { db.endTransaction() }
    }
    fun approve(expiry: Long, mode: String): String = transaction { db ->
        val now=System.currentTimeMillis()
        require(expiry > now)
        db.execSQL("UPDATE tasks SET state='expired' WHERE state='approved' AND expiry<=?",arrayOf(now))
        check(db.rawQuery("SELECT id FROM tasks WHERE state='approved'",null).use { !it.moveToFirst() }) {
            "An approval is already outstanding. Use or cancel it first."
        }
        val id=UUID.randomUUID().toString()
        db.execSQL("INSERT INTO tasks VALUES(?,?,?,?,?,'approved')",arrayOf(id,"cal.helper",Apps.SLOTS,expiry,mode))
        id
    }
    fun status(task: String) = readableDatabase.rawQuery("SELECT state,expiry FROM tasks WHERE id=?",arrayOf(task)).use {
        if (!it.moveToFirst()) "unknown" else if (it.getString(0)=="approved" && it.getLong(1)<=System.currentTimeMillis()) "expired" else it.getString(0)
    }
    fun cancel(task: String): String = transaction { db ->
        db.execSQL("UPDATE tasks SET state='canceled' WHERE id=? AND state='approved'",arrayOf(task))
        status(task)
    }
    fun ticket(task: String, entity: String, key: String): String = transaction { db ->
        val now = System.currentTimeMillis()
        db.execSQL("DELETE FROM tickets WHERE issued<?",arrayOf(now-30000))
        val token=UUID.randomUUID().toString()
        db.execSQL("INSERT INTO tickets VALUES(?,?,?,?,?)",arrayOf(token,task,entity,key,now))
        token
    }
    private fun denied(reason: String) = JSONObject().put("denied",reason).toString()
    fun release(entity: String, key: String, task: String, ticket: String, order: String): String = transaction { db ->
        val bound=db.delete("tickets","token=? AND task=? AND entity=? AND key_id=? AND issued>=?",
            arrayOf(ticket,task,entity,key,(System.currentTimeMillis()-30000).toString()))
        if (bound!=1) return@transaction denied("binding")
        db.rawQuery("SELECT recipient,slots,expiry,mode,state FROM tasks WHERE id=?", arrayOf(task)).use { row ->
            if (!row.moveToFirst()) return@transaction denied("unknown")
            val slots=row.getString(1)
            val expiry=row.getLong(2)
            val mode=row.getString(3)
            if (row.getString(0)!=entity) return@transaction denied("recipient")
            if (order.isNotEmpty() && order!=slots) return@transaction denied("order")
            if (row.getString(4)!="approved") return@transaction denied(row.getString(4))
            if (expiry<=System.currentTimeMillis()) return@transaction denied("expired")
            val view=StudyCalendar(ctx).snapshot(mode=="events")
            val payload=Interface.payload(mode,Slots.first(view.busy,slots.split(',')),view)
            if (expiry<=System.currentTimeMillis()) return@transaction denied("expired")
            db.execSQL("UPDATE tasks SET state='used' WHERE id=?", arrayOf(task))
            payload
        }
    }
    companion object {
        private var instance: Tasks? = null
        @Synchronized fun get(ctx: Context) = instance ?: Tasks(ctx.applicationContext).also { instance=it }
    }
}
