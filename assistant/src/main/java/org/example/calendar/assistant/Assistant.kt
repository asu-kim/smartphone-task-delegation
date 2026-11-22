package org.example.calendar.assistant
import android.content.Context
import org.example.calendar.*

class Assistant(private val ctx: Context) {
    private val prefs=ctx.getSharedPreferences("assistant",0)
    val task: String get()=prefs.getString("task","")!!
    val expiry: Long get()=prefs.getLong("expiry",0)
    val authStatus: String get()=prefs.getString("auth","idle")!!
    fun remember(id: String, end: Long) {
        check(prefs.edit().putString("task",id).putLong("expiry",end).commit())
    }
    fun nextApproval() {
        if (task.isNotEmpty() && ctx.withBroker { it.status(task) }=="approved") error("Use or cancel the current approval first")
        if (authStatus!="idle") revoke()
    }
    fun grant(): String = synchronized(policyLock) {
        check(ctx.withBroker { it.status(task) }=="approved") { "Approval is no longer active" }
        if (authStatus=="granted") return@synchronized "DelegationGrant"
        if (authStatus!="idle") revoke()
        val seconds=((expiry-System.currentTimeMillis())/1000L).coerceIn(1L,600L)
        setStatus("grant pending")
        val ack=Sst.get(ctx).call("privilege","DelegationGrant",seconds)
        setStatus("granted")
        ack
    }
    fun handoff() {
        check(authStatus=="granted")
        ctx.withService(Apps.HELPER,"HelperService") { IHelper.Stub.asInterface(it).offer(task) }
    }
    fun cancelLocal()=ctx.withBroker { it.cancel(task) }
    fun revoke(): String = synchronized(policyLock) {
        setStatus("revoke pending")
        val ack=Sst.get(ctx).call("privilege","DelegationRevoke",1)
        setStatus("idle")
        ack
    }
    private fun setStatus(value:String) { check(prefs.edit().putString("auth",value).commit()) }
    companion object { private val policyLock=Any() }
}
