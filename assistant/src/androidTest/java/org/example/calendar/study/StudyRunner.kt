package org.example.calendar.study

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import org.example.calendar.*
import org.example.calendar.assistant.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Runs as the assistant. Each callee stays in its installed application process. */
class StudyRunner : Instrumentation() {
    private lateinit var activity: MainActivity
    private val agent get()=activity.assistant
    private lateinit var rows: File
    private var failures=0
    private val oracle=listOf("10:00","10:00","10:00","10:00","11:00","11:00","14:00","none")
    private var office: String?=null
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); office=arguments?.getString("office"); start() }
    override fun onStart() {
        office?.let { OfficeStudy(this).run(it); return }
        rows=File(targetContext.filesDir,"observations.jsonl")
        rows.writeText("")
        try {
            activity=startActivitySync(Apps.intent(Apps.ASSISTANT,"MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            clean()
            gates()
            for (mode in listOf("events","busy","slot")) for (mask in 0..7) {
                trial("$mode-$mask") {
                    approve(mask,mode); grantAndOffer()
                    val reply=received()
                    val actual=JSONObject(reply).getString("slot")
                    record("payload","mode" to mode,"mask" to mask,"driver" to "scripted","wire" to reply,
                        "oracle" to oracle[mask],"correct" to (actual==oracle[mask]))
                    check(actual==oracle[mask])
                }
            }
            trial("model") {
                approve(5,"slot",model=true); grantAndOffer()
                val reply=received()
                val info=targetContext.getSharedPreferences("model",0)
                record("model","model" to "all-MiniLM-L6-v2","runtime" to "ONNX Runtime Android",
                    "input" to "Find a time for our next meeting","intent" to info.getString("intent",""),
                    "cosine" to info.getFloat("score",0f).toDouble(),"wire" to reply)
                check(JSONObject(reply).getString("slot")=="11:00")
            }
        } catch(e:Throwable) { fail("setup",e) }
        val summary=Bundle().apply { putInt("failures",failures); putString("stream","Calendar trials finished with $failures failure(s).\n") }
        finish(if(failures==0) Activity.RESULT_OK else Activity.RESULT_CANCELED,summary)
    }
    private fun record(kind:String,vararg fields: Pair<String,Any?>) {
        val json=JSONObject().put("kind",kind)
        fields.forEach { json.put(it.first,it.second ?: JSONObject.NULL) }
        rows.appendText(json.toString()+"\n")
    }
    private fun fail(name:String,e:Throwable) {
        failures++
        record("failure","case" to name,"error" to (e.message ?: e.javaClass.simpleName))
    }
    private fun phase(name: String) {
        sendStatus(1,Bundle().apply { putString("phase",name) })
    }
    private fun trial(name:String,body:()->Unit) {
        phase(name)
        try { body() } catch(e:Throwable) { fail(name,e) }
        finally { try { clean() } catch(e:Throwable) { fail("$name cleanup",e) } }
    }
    private fun clean() {
        if (agent.task.isNotEmpty() && targetContext.withBroker { it.status(agent.task) }=="approved") agent.cancelLocal()
        agent.nextApproval()
    }
    private fun waitFor(message:String,action:()->Boolean) {
        val until=SystemClock.elapsedRealtime()+15000
        while(SystemClock.elapsedRealtime()<until) { if(action()) return; SystemClock.sleep(35) }
        error(message)
    }
    private fun approve(mask:Int, mode:String, ttl:Long=600000,model:Boolean=false) {
        val pattern=targetContext.withService(Apps.BROKER,"FixtureService") {
            IFixture.Stub.asInterface(it).configure(mask,mode,ttl)
        }
        check(pattern==mask.toString(2).padStart(3,'0'))
        val previous=agent.task
        runOnMainSync { activity.requestApproval(model) }
        waitFor("Owner approval button unavailable") {
            val nodes=uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText("Approve one use").orEmpty()
            val button=nodes.firstOrNull { it.packageName==Apps.BROKER && it.text=="Approve one use" }
            button?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true
        }
        waitFor("Approval result missing") { agent.task.isNotEmpty() && agent.task!=previous }
    }
    private fun grantAndOffer() { check(agent.grant()=="DelegationGrant"); agent.handoff() }
    private fun <T> helper(block:(IProbe)->T): T = targetContext.withService(Apps.HELPER,"ProbeService") {
        block(IProbe.Stub.asInterface(it))
    }
    private fun connect(): String = helper { it.connect() }
    private fun received(order:String=""): String = helper {
        val id=it.connect(); check(!id.startsWith("error|")) { id }
        try { it.redeem(id,agent.task,order) } finally { it.finish(id) }
    }
    private fun gate(name:String,actual:String,expected:String) {
        record("access","case" to name,"observed" to actual,"expected" to expected,"pass" to (actual==expected))
        check(actual==expected) { "$name received $actual" }
    }
    private fun noKey(name:String) {
        val local=targetContext.withBroker { it.status(agent.task) }
        val attempt=JSONObject(helper { it.attemptFresh(agent.task) })
        record("fresh","case" to name,"local" to local,"freshKey" to attempt.getBoolean("freshKey"),
            "authReply" to attempt.getString("authReply"),"helperPayload" to attempt.get("helperPayload"))
        check(!attempt.getBoolean("freshKey") && attempt.isNull("helperPayload") &&
            attempt.getString("authReply").contains("Auth alert! code: 1")) { "Fresh redemption returned $attempt" }
    }
    private fun gates() {
        trial("absent-granted-repeat") {
            approve(5,"slot")
            // Stage the real opaque handle while the policy is absent, so Auth is the only missing prerequisite.
            targetContext.withService(Apps.HELPER,"HelperService") { IHelper.Stub.asInterface(it).offer(agent.task) }
            phase("pre-grant fresh request")
            noKey("before grant")
            phase("grant and fresh redemption")
            gate("grant acknowledgment",agent.grant(),"DelegationGrant"); agent.handoff()
            gate("fresh after grant",received(),"""{"slot":"11:00"}""")
            phase("repeat")
            gate("repeat",received(),"""{"denied":"used"}""")
        }
        trial("revocation") {
            approve(5,"slot"); grantAndOffer()
            val held=connect(); check(!held.startsWith("error|"))
            try {
                gate("unused before cancel",targetContext.withBroker { it.status(agent.task) },"approved")
                phase("cancel and revoke")
                gate("local cancellation",agent.cancelLocal(),"canceled")
                gate("revoke acknowledgment",agent.revoke(),"DelegationRevoke")
                phase("post-revoke fresh request")
                noKey("fresh after revoke")
                phase("pre-existing session after cancellation")
                gate("established before cancel",helper { it.redeem(held,agent.task,"") },"""{"denied":"canceled"}""")
            } finally { helper { it.finish(held) } }
        }
        trial("wrong recipient") {
            approve(5,"slot"); grantAndOffer()
            gate("helper cannot cancel via Binder",helper { it.checkCancelCaller(agent.task) },"SecurityException")
            gate("other SST recipient",Peer(targetContext).receive(agent.task),"""{"denied":"recipient"}""")
            gate("intended after wrong recipient",received(),"""{"slot":"11:00"}""")
        }
        trial("different order") {
            approve(5,"slot"); grantAndOffer()
            gate("changed order",received("14:00,11:00,10:00"),"""{"denied":"order"}""")
            gate("intended after changed order",received(),"""{"slot":"11:00"}""")
        }
        trial("expiry") {
            approve(5,"slot",4500); grantAndOffer()
            val held=connect(); check(!held.startsWith("error|"))
            try {
                SystemClock.sleep((agent.expiry-System.currentTimeMillis()+70).coerceAtLeast(0))
                gate("expired at release",helper { it.redeem(held,agent.task,"") },"""{"denied":"expired"}""")
            } finally { helper { it.finish(held) } }
        }
        trial("concurrent") {
            approve(5,"slot"); grantAndOffer()
            helper { peer ->
                val sessions=listOf(peer.connect(),peer.connect())
                check(sessions.none { it.startsWith("error|") })
                val pool=Executors.newFixedThreadPool(2)
                try {
                    val barrier=CyclicBarrier(2)
                    val results=sessions.map { id -> pool.submit<String> { barrier.await(4,TimeUnit.SECONDS); peer.redeem(id,agent.task,"") } }
                        .map { it.get(15,TimeUnit.SECONDS) }
                    record("concurrent","wire" to JSONArray(results))
                    check(results.sorted()==listOf("""{"denied":"used"}""","""{"slot":"11:00"}"""))
                } finally { pool.shutdownNow(); sessions.forEach { peer.finish(it) } }
            }
        }
    }
}
