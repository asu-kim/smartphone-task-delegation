package org.example.calendar.broker
import android.app.Service
import android.content.Intent
import org.example.calendar.*

class BrokerService : Service() {
    private val tasks by lazy { Tasks.get(this) }
    override fun onBind(intent: Intent) = object : IBroker.Stub() {
        override fun ready() { Apps.requireCaller(this@BrokerService, Apps.ASSISTANT, Apps.HELPER); startListener() }
        override fun cancel(task: String): String { Apps.requireCaller(this@BrokerService, Apps.ASSISTANT); return tasks.cancel(task) }
        override fun status(task: String): String { Apps.requireCaller(this@BrokerService, Apps.ASSISTANT); return tasks.status(task) }
        override fun reconcile(recipient: String, grant: Boolean): String {
            Apps.requireCaller(this@BrokerService, Apps.ASSISTANT)
            startListener()
            return ServicePolicy.get(this@BrokerService).reconcile(recipient,grant)
        }
        override fun policyStatus(recipient: String): String {
            Apps.requireCaller(this@BrokerService, Apps.ASSISTANT)
            return ServicePolicy.get(this@BrokerService).status(recipient)
        }
        override fun bindSession(task: String, keyId: String): String {
            val pkg=Apps.requireCaller(this@BrokerService, Apps.HELPER, Apps.ASSISTANT)
            return tasks.ticket(task,"cal."+pkg.substringAfterLast('.'),keyId)
        }
    }
    private fun startListener() {
        synchronized(BrokerService::class.java) {
            if (!listening) {
                val sst=Sst.get(this)
                sst.release={ entity,key,task,ticket,order,operation,phase ->
                    val result=tasks.release(entity,key,task,ticket,order,operation,phase)
                    Interface.completed(this,entity,key,task,operation,phase,result)
                    if(entity=="cal.office" && phase=="commit" && operation!="list_grants" &&
                        !org.json.JSONObject(result).has("denied")) ServicePolicy.get(this).settle(entity)
                    result
                }
                sst.call("listen")
                listening=true
                ServicePolicy.get(this).recoverOfficeLease()
            }
        }
    }
    companion object { private var listening=false }
}
