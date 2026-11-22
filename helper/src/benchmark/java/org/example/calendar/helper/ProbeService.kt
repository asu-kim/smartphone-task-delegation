package org.example.calendar.helper
import android.app.Service
import android.content.Intent
import org.example.calendar.*

class ProbeService : Service() {
    override fun onBind(intent: Intent) = object : IProbe.Stub() {
        private fun peer(): Peer {
            Apps.requireCaller(this@ProbeService,Apps.ASSISTANT)
            return Peer(this@ProbeService)
        }
        override fun connect(): String = try { peer().open() } catch(e:Exception) {
            "error|"+generateSequence<Throwable>(e){it.cause}.last().message
        }
        override fun redeem(keyId:String,task:String,order:String): String {
            val client=peer()
            check(task==getSharedPreferences("inbox",0).getString("task","")) { "No matching handoff" }
            return client.exchange(keyId,task,order)
        }
        override fun checkCancelCaller(task:String): String {
            Apps.requireCaller(this@ProbeService,Apps.ASSISTANT)
            return try { this@ProbeService.withBroker { it.cancel(task) } } catch(e:SecurityException) { "SecurityException" }
        }
        override fun finish(keyId:String)=peer().close(keyId)
    }
}
