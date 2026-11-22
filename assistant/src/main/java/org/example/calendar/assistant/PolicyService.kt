package org.example.calendar.assistant

import android.app.Service
import android.content.Intent
import org.example.calendar.*

class PolicyService : Service() {
    override fun onBind(intent: Intent) = object : IPolicy.Stub() {
        override fun request(action: String, subject: String, seconds: Long): String {
            Apps.requireCaller(this@PolicyService, Apps.BROKER)
            require(subject in listOf("Helper", "Office"))
            require(action in listOf("DelegationGrant", "DelegationRevoke"))
            return Sst.get(this@PolicyService).call("privilege", action, seconds, subject)
        }
    }
}
