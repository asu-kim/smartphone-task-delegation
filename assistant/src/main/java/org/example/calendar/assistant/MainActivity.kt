package org.example.calendar.assistant

import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import org.example.calendar.*

class MainActivity : Screen() {
    val assistant by lazy { Assistant(this) }
    private lateinit var status: TextView
    private lateinit var policy: TextView
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        title("Scheduling assistant")
        line("Choose one meeting time",22)
        status=line(if(assistant.task.isEmpty()) "Ready to request approval." else "Last approval is on file.")
        policy=line("SST · "+assistant.authStatus,16)
        button("Review meeting times") { requestApproval(false) }
        button("Use on-device model") { requestApproval(true) }
        button("Delegate to helper") {
            runAction(status) {
                assistant.grant(); assistant.handoff()
                runOnUiThread {
                    policy.text="SST · grant acknowledged"
                    startActivity(Apps.intent(Apps.HELPER,"HelperActivity"))
                }
                "Opaque task sent to scheduling helper."
            }
        }
        button("Cancel approval") {
            Thread {
                val local=try { assistant.cancelLocal() } catch(e:Exception) {
                    runOnUiThread { status.text="Broker cancellation failed · "+e.message }; return@Thread
                }
                runOnUiThread { status.text="Broker · $local"; policy.text="SST · revocation requested" }
                try {
                    assistant.revoke()
                    runOnUiThread { policy.text="SST · revoke acknowledged" }
                } catch(e:Exception) {
                    runOnUiThread { policy.text="SST · revoke pending. Retry revocation." }
                }
            }.start()
        }
        button("Retry revocation") { runAction(policy) { assistant.revoke(); "SST · revoke acknowledged" } }
    }

    fun requestApproval(model: Boolean) {
        runAction(status) {
            assistant.nextApproval()
            if (model) {
                val (intent,score)=IntentModel(this).classify("Find a time for our next meeting")
                getSharedPreferences("model",0).edit().putString("intent",intent).putFloat("score",score.toFloat()).commit()
                check(intent=="schedule") { "Model selected $intent" }
            }
            runOnUiThread { startActivityForResult(Apps.intent(Apps.BROKER,"ApprovalActivity"),42) }
            if (model) "MiniLM requested meeting approval." else "Waiting for owner approval."
        }
    }
    @Deprecated("Platform activity result contract")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=42) return
        if(resultCode==RESULT_OK && data!=null) {
            assistant.remember(data.getStringExtra("task")!!,data.getLongExtra("expiry",0))
            status.text="Owner approved three meeting times. Ready to delegate."
        } else status.text="Owner declined."
    }
}
