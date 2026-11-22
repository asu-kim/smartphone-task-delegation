package org.example.calendar.assistant

import android.content.Context
import org.example.calendar.*
import org.json.JSONObject

class Assistant(private val ctx: Context) {
    private val prefs=ctx.getSharedPreferences("assistant",0)
    val task: String get()=prefs.getString("task","")!!
    val expiry: Long get()=prefs.getLong("expiry",0)
    val authStatus: String get()=prefs.getString("auth","idle")!!
    fun records(): Map<String,JSONObject> {
        val saved=JSONObject(prefs.getString("handles","{}")!!)
        return saved.keys().asSequence().associateWith { saved.getJSONObject(it) }
    }
    fun remember(id: String, end: Long, peer: String="cal.helper", operation: String="first_available") = synchronized(lock) {
        val saved=JSONObject(prefs.getString("handles","{}")!!)
        saved.put(id,JSONObject().put("recipient",peer).put("operation",operation).put("expiry",end))
        check(prefs.edit().putString("handles",saved.toString()).putString("task",id).putLong("expiry",end).commit())
    }
    private fun peer(id: String)=records()[id]?.getString("recipient") ?: "cal.helper"
    fun nextApproval() {
        // A completed legacy helper trial can be followed by a fresh policy trial.
        if (authStatus!="idle") revoke("cal.helper")
    }
    fun grant(id: String=task): String {
        val recipient=peer(id)
        val ack=ctx.withBroker {
            check(it.status(id)=="approved") { "Approval is no longer active" }
            it.reconcile(recipient,true)
        }
        if(recipient=="cal.helper") prefs.edit().putString("auth","granted").commit()
        return ack
    }
    fun handoff() {
        check(peer(task)=="cal.helper" && ctx.withBroker { it.status(task) }=="approved")
        ctx.withService(Apps.HELPER,"HelperService") { IHelper.Stub.asInterface(it).offer(task) }
    }
    fun cancelLocal(id: String=task)=ctx.withBroker { it.cancel(id) }
    fun revoke(recipient: String=peer(task)): String {
        val result=ctx.withBroker { it.reconcile(recipient,false) }
        if(recipient=="cal.helper" && result!="retained") prefs.edit().putString("auth","idle").commit()
        return result
    }
    fun withdraw(id: String): Pair<String,String> = cancelLocal(id) to revoke(peer(id))
    companion object { private val lock=Any() }
}
