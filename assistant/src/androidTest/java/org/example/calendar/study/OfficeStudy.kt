package org.example.calendar.study

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.ContentProviderOperation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.ContactsContract as C
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.view.accessibility.AccessibilityNodeInfo
import org.example.calendar.*
import org.example.calendar.assistant.MainActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** The host controls only this test instrumentation using an app-private mailbox. */
class OfficeStudy(private val runner: Instrumentation) {
    private val ctx get()=runner.targetContext
    private lateinit var activity: MainActivity
    private val agent get()=activity.assistant
    private val known=mapOf("Arden Vale" to "arden.vale@example.invalid","Mira Finch" to "mira.finch@example.invalid")
    private var pendingCancel: CompletableFuture<Pair<String,String>>?=null
    private var lastPicker=""
    private fun fixture(block:(IFixture)->String)=ctx.withService(Apps.BROKER,"FixtureService") { block(IFixture.Stub.asInterface(it)) }
    private fun waitFor(label: String, timeout: Long=25000, test:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<end) { if(test()) return; SystemClock.sleep(40) }
        val root=runner.uiAutomation.rootInActiveWindow
        val diagnostics=mutableListOf<String>()
        fun inspect(n: AccessibilityNodeInfo) {
            val value=n.text?.toString().orEmpty()
            if(value.startsWith("The picker") || value.startsWith("Unexpected picker") || value.startsWith("Contact selection") ||
               value.startsWith("Choose a single") || value in listOf("Choose the invitation addressee.","Done","Preview")) diagnostics.add(value)
            for(i in 0 until n.childCount) n.getChild(i)?.let { inspect(it) }
        }
        if(root!=null) inspect(root)
        error("Timed out at "+label+" in "+root?.packageName+" "+diagnostics)
    }
    private fun seedContacts() {
        runner.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.READ_CONTACTS,Manifest.permission.WRITE_CONTACTS)
        try {
            for ((name,address) in known) {
                val resolver=ctx.contentResolver
                val exists=resolver.query(Email.CONTENT_URI,arrayOf(Email._ID),Email.ADDRESS+"=?",arrayOf(address),null)!!.use { it.moveToFirst() }
                if(exists) continue
                val ops=arrayListOf(ContentProviderOperation.newInsert(C.RawContacts.CONTENT_URI)
                    .withValue(C.RawContacts.ACCOUNT_TYPE,null).withValue(C.RawContacts.ACCOUNT_NAME,null).build())
                ops.add(ContentProviderOperation.newInsert(C.Data.CONTENT_URI).withValueBackReference(C.Data.RAW_CONTACT_ID,0)
                    .withValue(C.Data.MIMETYPE,StructuredName.CONTENT_ITEM_TYPE).withValue(StructuredName.DISPLAY_NAME,name).build())
                ops.add(ContentProviderOperation.newInsert(C.Data.CONTENT_URI).withValueBackReference(C.Data.RAW_CONTACT_ID,0)
                    .withValue(C.Data.MIMETYPE,Email.CONTENT_ITEM_TYPE).withValue(Email.ADDRESS,address).withValue(Email.TYPE,Email.TYPE_WORK).build())
                resolver.applyBatch(C.AUTHORITY,ops)
            }
        } finally { runner.uiAutomation.dropShellPermissionIdentity() }
    }
    private fun click(text: String, pkg: String): Boolean {
        val root=runner.uiAutomation.rootInActiveWindow ?: return false
        if(root.packageName?.toString()!=pkg) return false
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if(node.text?.toString()?.equals(text,true)==true || node.contentDescription?.toString()?.equals(text,true)==true) return node
            for(i in 0 until node.childCount) { val child=node.getChild(i) ?: continue; find(child)?.let { return it } }
            return null
        }
        val found=find(root) ?: return false
        val rect=android.graphics.Rect()
        found.getBoundsInScreen(rect)
        if(rect.isEmpty) return false
        val now=SystemClock.uptimeMillis()
        for(action in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)) {
            val event=android.view.MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,rect.exactCenterX(),rect.exactCenterY(),0)
            event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
            try { runner.uiAutomation.injectInputEvent(event,true) } finally { event.recycle() }
        }
        return true
    }
    private fun approveShown(operation:String, name:String): String {
        val previous=agent.task
        if(operation=="prepare_invitation") {
            val address=known.getValue(name)
            waitFor("open picker") { click("Choose contact email",Apps.BROKER) }
            val picker=if(android.os.Build.VERSION.SDK_INT >= 37) "com.android.contactspicker"
                else "com.samsung.android.app.contacts"
            waitFor("select synthetic contact") {
                val pkg=runner.uiAutomation.rootInActiveWindow?.packageName?.toString()
                if(pkg==picker) { lastPicker=pkg; click(name,pkg) || click(address,pkg) } else false
            }
            waitFor("picker result") {
                val root=runner.uiAutomation.rootInActiveWindow
                if(root?.packageName?.toString()==Apps.BROKER) root.findAccessibilityNodeInfosByText(address).isNotEmpty()
                else { for (label in listOf("Done","Allow","Select","Share","Continue")) if(click(label,picker)) break; false }
            }
        }
        waitFor("owner approval") { click("Approve one use",Apps.BROKER) }
        waitFor("approved handle") { agent.task!=previous && agent.records()[agent.task]?.getString("operation")==operation }
        waitFor("service grant") { ctx.withBroker { it.policyStatus("cal.office") }=="granted" }
        return agent.task
    }
    private fun command(input: JSONObject): JSONObject {
        val result=JSONObject()
        val task=input.optString("task")
        when(input.getString("cmd")) {
            "fixture" -> result.put("bits",fixture { it.officeFixture(input.getInt("mask"),input.getString("mode"),input.optLong("ttl",600000)) })
            "approve" -> {
                val operation=input.getString("operation")
                runner.runOnMainSync { activity.reviewOffice(operation) }
                result.put("task",approveShown(operation,input.optString("contact","Arden Vale")))
                result.put("expiry",agent.expiry)
                if(operation=="prepare_invitation") result.put("picker",lastPicker)
            }
            "model" -> {
                activity.latestProposal=null
                runner.runOnMainSync { activity.proposeOffice(input.getString("request")) }
                waitFor("phone generation",100000) { activity.latestProposal!=null }
                val (raw,calls)=activity.latestProposal!!
                val approvals=JSONArray()
                for(op in calls) approvals.put(JSONObject().put("operation",op).put("task",approveShown(op,"Arden Vale")))
                result.put("raw",raw).put("inference_ms",activity.inferenceMillis).put("approvals",approvals).put("calls",JSONArray(calls))
            }
            "cancel" -> {
                val state = agent.cancelLocal(task)
                val policy = if (input.optString("policy") == "service-wide")
                    fixture { it.withdrawOfficePolicy(task,input.getString("sibling")) }
                else agent.revoke(agent.records().getValue(task).getString("recipient"))
                result.put("state",state).put("policy",policy)
            }
            "snapshot" -> return JSONObject(fixture { it.grantSnapshot(task) })
            "regrant" -> result.put("policy",agent.grant(task))
            "clock" -> result.put("now",System.currentTimeMillis())
            "listen" -> { ctx.withBroker { it.ready() }; result.put("ready",true) }
            "retry" -> result.put("policy",agent.revoke("cal.office"))
            "state" -> result.put("state",ctx.withBroker { it.status(task) })
            "count" -> result.put("count",fixture { it.inspect("") }.toInt())
            "drafts" -> result.put("drafts",JSONArray(fixture { it.inspect(task) }))
            "barrier" -> result.put("barrier",fixture { it.barrier(input.getString("action"),task) })
            "cancelAsync" -> { pendingCancel=CompletableFuture.supplyAsync { agent.withdraw(task) }; result.put("started",true) }
            "join" -> { val (state,policy)=pendingCancel!!.get(45,TimeUnit.SECONDS); result.put("state",state).put("policy",policy) }
            else -> error("Unknown phone command")
        }
        return result
    }
    private fun emit(row:JSONObject) = runner.sendStatus(1,Bundle().apply { putString("office",row.toString()) })
    fun run(channel:String) {
        require(channel.matches(Regex("[0-9a-f]{32}")))
        try {
            activity=runner.startActivitySync(Apps.intent(Apps.ASSISTANT,"MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            seedContacts()
            for ((id,record) in agent.records()) if(record.getString("recipient")=="cal.office") {
                if(ctx.withBroker { it.status(id) }=="approved") agent.cancelLocal(id)
            }
            agent.revoke("cal.office")
            ctx.withBroker { it.ready() }
            val file=File(ctx.filesDir,"office-"+channel)
            emit(JSONObject().put("ready",true))
            while(true) {
                waitFor("study command",180000) { file.exists() }
                val input=JSONObject(file.readText()); check(file.delete())
                if(input.getString("cmd")=="stop") break
                val result=try { command(input) } catch(e:Throwable) {
                    JSONObject().put("error",generateSequence(e){it.cause}.last().toString())
                }
                emit(result.put("id",input.getInt("id")))
            }
            runner.finish(Activity.RESULT_OK,Bundle())
        } catch(e:Throwable) {
            emit(JSONObject().put("error",generateSequence(e){it.cause}.last().toString()))
            runner.finish(Activity.RESULT_CANCELED,Bundle())
        }
    }
}
