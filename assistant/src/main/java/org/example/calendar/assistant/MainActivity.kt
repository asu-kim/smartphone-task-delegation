package org.example.calendar.assistant

import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import org.example.calendar.*

class MainActivity : Screen() {
    val assistant by lazy { Assistant(this) }
    private lateinit var status: TextView
    private lateinit var policy: TextView
    private val pending=ArrayDeque<String>()
    @Volatile var latestProposal: Pair<String,List<String>>? = null
    @Volatile var inferenceMillis=0L
    private lateinit var grants: android.widget.LinearLayout
    private var openTroubleshooting: () -> Unit = {}
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        title("Scheduling assistant","Choose one meeting time")
        status=status(if(assistant.task.isEmpty()) "Ready to request approval." else "Last approval is on file.")
        policy=caption("SST · "+assistant.authStatus)

        card("Meet with the helper","You approve the times. The helper only learns the one that is free.") {
            step(1,"Approve meeting times")
            button("Review meeting times",Style.PRIMARY) { requestApproval(false) }
            button("Use on-device model") { requestApproval(true) }
            step(2,"Hand off to the helper")
            button("Delegate to helper",Style.PRIMARY) {
                runAction(status) {
                    assistant.grant(); assistant.handoff()
                    runOnUiThread {
                        policy.text="SST · grant acknowledged"
                        startActivity(Apps.intent(Apps.HELPER,"HelperActivity"))
                    }
                    "Opaque task sent to scheduling helper."
                }
            }
            button("Cancel approval",Style.DANGER) {
                status.text="Canceling…"
                Thread {
                    val local=try { assistant.cancelLocal() } catch(e:Exception) {
                        runOnUiThread { status.text="Broker cancellation failed · "+e.message }; return@Thread
                    }
                    runOnUiThread { status.text="Broker · $local"; policy.text="SST · revocation requested" }
                    try {
                        val result=assistant.revoke()
                        runOnUiThread { policy.text="SST · "+result }
                    } catch(e:Exception) {
                        runOnUiThread { policy.text="SST · revoke pending. Retry revocation."; openTroubleshooting() }
                    }
                }.start()
            }
        }

        card("Office agent","Each task you approve can run once.") {
            label("Ask in your own words")
            val request=android.widget.EditText(this).apply {
                hint="e.g. Find a time and draft an invitation"
                inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_GO
            }
            addControl(request)
            val propose=button("Propose office tasks on this device",Style.PRIMARY) { proposeOffice(request.text.toString()) }
            request.setOnEditorActionListener { _,_,_ -> propose.performClick(); true }
            label("Or choose a task")
            button("Review office scheduling") { reviewOffice("first_available") }
            button("Review office invitation") { reviewOffice("prepare_invitation") }
            label("Active approvals")
            grants=android.widget.LinearLayout(this).apply { orientation=android.widget.LinearLayout.VERTICAL }
            addControl(grants)
        }

        openTroubleshooting=expandable("Troubleshooting") {
            caption("Use these only if a cancellation did not reach the authorization service.")
            button("Retry revocation") { runAction(policy) { "SST · "+assistant.revoke() } }
            button("Retry office policy") { runAction(policy) { "Office SST · "+assistant.revoke("cal.office") } }
        }
        refreshGrants()
    }
    private fun describe(operation: String)=when(operation) {
        "first_available" -> "Find the first available time"
        "prepare_invitation" -> "Prepare an unsent invitation"
        else -> operation
    }
    private fun refreshGrants() {
        work.execute {
            val live=assistant.records().filter { (id,record) ->
                record.getString("recipient")=="cal.office" && record.getLong("expiry")>System.currentTimeMillis() &&
                    withBroker { it.status(id) }=="approved"
            }
            runOnUiThread {
                grants.removeAllViews()
                inside(grants) {
                    if(live.isEmpty()) caption("No active approvals.")
                    for ((id,record) in live) {
                        val ends=java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(java.time.ZoneId.systemDefault())
                            .format(java.time.Instant.ofEpochMilli(record.getLong("expiry")))
                        line(describe(record.getString("operation"))+" · ends "+ends,15)
                        button("Cancel "+record.getString("operation")+" "+id.take(8),Style.DANGER) { runAction(status) {
                            val result=assistant.withdraw(id)
                            refreshGrants()
                            "Broker · "+result.first+" / SST · "+result.second
                        } }
                    }
                }
            }
        }
    }
    fun reviewOffice(operation: String) {
        require(operation in OfficeModel.operations)
        startActivityForResult(Apps.intent(Apps.BROKER,"ApprovalActivity").putExtra("recipient","cal.office").putExtra("operation",operation),43)
    }
    fun proposeOffice(request: String) {
        runAction(status) {
            require(request.isNotBlank())
            val start=android.os.SystemClock.elapsedRealtime()
            val proposal=OfficeModel.propose(request)
            inferenceMillis=android.os.SystemClock.elapsedRealtime()-start
            latestProposal=proposal
            runOnUiThread {
                pending.clear()
                pending.addAll(proposal.second)
                if(pending.isNotEmpty()) reviewOffice(pending.removeFirst())
            }
            "Proposed "+proposal.second.joinToString()
        }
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
        if(requestCode!=42 && requestCode!=43) return
        if(resultCode==RESULT_OK && data!=null) {
            val id=data.getStringExtra("task")!!
            val peer=data.getStringExtra("recipient") ?: "cal.helper"
            assistant.remember(id,data.getLongExtra("expiry",0),peer,data.getStringExtra("operation") ?: "first_available")
            if(requestCode==43) {
                refreshGrants()
                runAction(policy) {
                    val result=assistant.grant(id)
                    runOnUiThread {
                        refreshGrants()
                        if(pending.isNotEmpty()) reviewOffice(pending.removeFirst())
                    }
                    "Office SST · "+result
                }
                status.text="Office task approved."
                return
            }
            status.text="Owner approved three meeting times. Ready to delegate."
        } else { pending.clear(); status.text="Owner declined." }
    }
}
