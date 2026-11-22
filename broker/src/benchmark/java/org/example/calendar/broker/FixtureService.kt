package org.example.calendar.broker

import android.app.Service
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import org.example.calendar.*
import org.json.JSONArray
import org.json.JSONObject

class FixtureService : Service() {
    private fun checkCaller() { Apps.requireCaller(this,Apps.ASSISTANT) }
    private fun seed(mask: Int, mode: String, ttl: Long, office: Boolean): String {
        checkCaller()
        require(mode in listOf("events","busy","slot","email") && ttl in 100L..600000L)
        val state=StudyCalendar(this,office).seed(mask)
        check(getSharedPreferences("fixture",0).edit().putString("mode",mode).putLong("ttl",ttl).commit())
        return state.joinToString("") { if(it) "1" else "0" }
    }
    override fun onBind(intent: Intent) = object : IFixture.Stub() {
        override fun configure(mask: Int, mode: String, ttlMillis: Long) = seed(mask,mode,ttlMillis,false)
        override fun officeFixture(mask: Int, mode: String, ttlMillis: Long) = seed(mask,mode,ttlMillis,true)
        override fun withdrawOfficePolicy(canceled: String, sibling: String): String {
            checkCaller()
            val tasks = Tasks.get(this@FixtureService)
            check(tasks.status(canceled) == "canceled" && tasks.status(sibling) == "approved")
            return ServicePolicy.get(this@FixtureService).withdrawPolicy("cal.office")
        }
        override fun grantSnapshot(task: String): String {
            checkCaller()
            SQLiteDatabase.openDatabase(getDatabasePath("approvals.db").path,null,SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT recipient,operation,slots,expiry,state FROM tasks WHERE id=?",arrayOf(task)).use { row ->
                    check(row.moveToFirst())
                    return JSONObject().put("recipient",row.getString(0)).put("operation",row.getString(1))
                        .put("slots",row.getString(2)).put("expiry",row.getLong(3)).put("state",row.getString(4))
                        .put("checked_ms",System.currentTimeMillis()).toString()
                }
            }
        }
        override fun barrier(command: String,task: String): String {
            checkCaller()
            when(command) {
                "entered" -> return TrialBarrier.entered().toString()
                "resume" -> TrialBarrier.resume()
                else -> TrialBarrier.arm(command,task)
            }
            return "ok"
        }
        override fun inspect(task: String): String {
            checkCaller()
            // A new read-only connection observes committed effects independently of Tasks.release.
            val drafts=JSONArray()
            SQLiteDatabase.openDatabase(getDatabasePath("approvals.db").path,null,SQLiteDatabase.OPEN_READONLY).use { db ->
                if (task.isEmpty()) return db.rawQuery("SELECT COUNT(*) FROM drafts",null).use { it.moveToFirst(); it.getInt(0).toString() }
                db.rawQuery("SELECT email,instant FROM drafts WHERE task=?",arrayOf(task)).use { cursor ->
                    while(cursor.moveToNext()) drafts.put(JSONObject().put("email",cursor.getString(0)).put("instant",cursor.getString(1)))
                }
            }
            return drafts.toString()
        }
    }
}
