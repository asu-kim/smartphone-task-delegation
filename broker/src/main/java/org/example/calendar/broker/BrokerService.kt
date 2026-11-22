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
        override fun bindSession(task: String, keyId: String): String {
            val pkg=Apps.requireCaller(this@BrokerService, Apps.HELPER, Apps.ASSISTANT)
            return tasks.ticket(task,"cal."+pkg.substringAfterLast('.'),keyId)
        }
    }
    private fun startListener() {
        synchronized(BrokerService::class.java) {
            if (!listening) {
                val sst=Sst.get(this)
                sst.release=tasks::release
                sst.call("listen")
                listening=true
            }
        }
    }
    companion object { private var listening=false }
}
