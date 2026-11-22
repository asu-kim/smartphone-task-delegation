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
        override fun redeem(keyId:String,task:String,order:String)=peer().exchange(keyId,task,order)
        override fun finish(keyId:String)=peer().close(keyId)
    }
}
