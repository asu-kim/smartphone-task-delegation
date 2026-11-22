package org.example.calendar.broker

import android.content.Context
import org.example.calendar.*

/** Approval insertion and policy decisions share this monitor, including the Auth round trip.
 * A retry always rereads the broker's live grants before it sends a withdrawal. */
class ServicePolicy private constructor(private val context: Context) {
    private val updates=java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
    private val tasks = Tasks.get(context)
    private val prefs = context.getSharedPreferences("service-policy", 0)
    private fun subject(peer: String) = when(peer) {
        "cal.helper" -> "Helper"
        "cal.office" -> "Office"
        else -> error("Unknown recipient")
    }
    fun status(peer: String) = prefs.getString(peer, "idle")!!
    @Synchronized fun approve(peer: String, operation: String, requestedEnd: Long, mode: String, email: String?): Pair<String, Long> {
        if (status(peer).endsWith("pending") && tasks.activeUntil(peer)==0L) {
            reconcile(peer,false)
        }
        val end = deadline(peer,requestedEnd)
        val task = tasks.approve(peer,operation,end,mode,email)
        if (peer == "cal.office") settle(peer,(end-System.currentTimeMillis()).coerceAtLeast(1))
        return task to end
    }
    fun settle(peer: String, delay: Long=0) {
        updates.schedule({ try { reconcile(peer,false) } catch (_: Exception) {
            // Leave the durable pending state for the next retry.
        } },delay,java.util.concurrent.TimeUnit.MILLISECONDS)
    }
    fun deadline(peer: String, requested: Long): Long {
        val lease = prefs.getLong("$peer.end",0)
        return if (status(peer) != "idle" && lease > System.currentTimeMillis()) minOf(requested,lease) else requested
    }
    fun recoverOfficeLease() {
        if(status("cal.office") != "idle") {
            val delay=(tasks.activeUntil("cal.office")-System.currentTimeMillis()).coerceAtLeast(0)
            settle("cal.office",delay)
        }
    }
    private fun save(peer: String, state: String, end: Long) {
        check(prefs.edit().putString(peer,state).putLong("$peer.end",end).commit())
    }
    private fun request(action: String, group: String, seconds: Long) = context.withService(Apps.ASSISTANT,"PolicyService") {
        IPolicy.Stub.asInterface(it).request(action,group,seconds)
    }
    @Synchronized fun reconcile(peer: String, activate: Boolean): String {
        val group = subject(peer)
        val now = System.currentTimeMillis()
        val active = tasks.activeUntil(peer) > now
        val state = status(peer)
        val end = prefs.getLong("$peer.end",0)
        if (!activate && active) return "retained"
        if (activate) {
            check(active) { "Approval is no longer active" }
            if (state == "granted" && now < end) return "DelegationGrant"
            // Repeating an ambiguous grant could install a second SST policy. A withdrawal
            // here could remove authority from a live sibling. Preserve the bounded lease.
            check(state == "idle" || now >= end + 1000) {
                "Policy acknowledgment pending. The broker retains the local grants."
            }
            val until = now + 600000
            save(peer,"grant pending",until)
            val ack = request("DelegationGrant",group,600)
            save(peer,"granted",until)
            return ack
        }
        return withdrawPolicy(peer)
    }
    // The benchmark fixture also invokes this same Auth operation after local cancellation.
    // The protected entry point above always retains the policy for a live task.
    @Synchronized internal fun withdrawPolicy(peer: String): String {
        if (status(peer) == "idle") return "idle"
        val end = prefs.getLong("$peer.end",0)
        save(peer,"revoke pending",end)
        try {
            val ack = request("DelegationRevoke",subject(peer),1)
            save(peer,"idle",0)
            return ack
        } catch (e: Exception) {
            if (System.currentTimeMillis() < end + 1000) throw e
            save(peer,"idle",0)
            return "lease expired"
        }
    }
    companion object {
        private var instance: ServicePolicy? = null
        @Synchronized fun get(ctx: Context) = instance ?: ServicePolicy(ctx.applicationContext).also { instance=it }
    }
}
