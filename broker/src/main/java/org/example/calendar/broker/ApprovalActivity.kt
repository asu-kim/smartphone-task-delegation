package org.example.calendar.broker

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.Data
import android.provider.ContactsPickerSessionContract as Picker
import android.widget.TextView
import org.example.calendar.*

class ApprovalActivity : Screen() {
    private var email: String? = null
    private lateinit var selected: TextView
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (callingPackage!=Apps.ASSISTANT || packageManager.checkSignatures(Apps.ASSISTANT,packageName)!=PackageManager.SIGNATURE_MATCH) {
            finish(); return
        }
        val recipient=intent.getStringExtra("recipient") ?: "cal.helper"
        val operation=intent.getStringExtra("operation") ?: "first_available"
        if (recipient !in listOf("cal.helper","cal.office") || operation !in listOf("first_available","prepare_invitation")) { finish(); return }
        val draft=operation=="prepare_invitation"
        val office=recipient=="cal.office"
        val ttl=Interface.ttl(this)
        title(if(draft) "Approve an unsent invitation" else "Approve meeting times")
        line(if(office) "Office agent · cal.office" else "Scheduling helper · cal.helper")
        line(if(office) "Monday, 12 April 2027 · UTC" else "Monday, 15 March 2027 · UTC")
        val mode=Interface.mode(this)
        if(draft) {
            line("Prepare one unsent invitation at 11:00 UTC in this broker.")
            email=state?.getString("selected")
            selected=line(email ?: "Choose the invitation addressee.")
            button("Choose contact email") {
                val pick=if(Build.VERSION.SDK_INT < 37) Intent(Intent.ACTION_PICK).setType(Email.CONTENT_TYPE)
                else Intent(Picker.ACTION_PICK_CONTACTS)
                    .putExtra(Intent.EXTRA_USE_SYSTEM_CONTACTS_PICKER,true)
                    .putStringArrayListExtra(Picker.EXTRA_PICK_CONTACTS_REQUESTED_DATA_FIELDS,arrayListOf(Email.CONTENT_ITEM_TYPE))
                    .putExtra(Picker.EXTRA_PICK_CONTACTS_SELECTION_LIMIT,1)
                try { startActivityForResult(pick,7) } catch(e:android.content.ActivityNotFoundException) { selected.text="System Contact Picker unavailable." }
            }
            line(if(mode=="email") "Benchmark control: share the selected email with the office agent before it requests the draft."
                else "The office agent receives a draft acknowledgment.")
        } else {
            line("10:00–10:30\n11:00–11:30\n14:00–14:30",24)
            line("First available in the order shown. Authorize one release.")
        }
        val policy=ServicePolicy.get(this)
        val deadline=policy.deadline(recipient,System.currentTimeMillis()+ttl)
        line("One use. Approval ends by ${java.time.Instant.ofEpochMilli(deadline)}.")
        val message=line("")
        button("Approve one use") {
            if(draft && email==null) { message.text="Select one email first."; return@button }
            runAction(message) {
                val (task,end)=policy.approve(recipient,operation,deadline,mode,email)
                runOnUiThread {
                    setResult(RESULT_OK,Intent().putExtra("task",task).putExtra("expiry",end)
                        .putExtra("recipient",recipient).putExtra("operation",operation))
                    finish()
                }
                "Approved"
            }
        }
        button("Decline") { setResult(RESULT_CANCELED); finish() }
    }
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("selected",email) }
    @Deprecated("Activity result")
    override fun onActivityResult(request: Int,result: Int,data: Intent?) {
        super.onActivityResult(request,result,data)
        if(request!=7) return
        if(result!=RESULT_OK) { selected.text="Contact selection canceled."; return }
        val uri=data?.data ?: data?.clipData?.let { if(it.itemCount==1) it.getItemAt(0).uri else null }
        if(uri==null) { selected.text="The picker returned no selection URI."; return }
        if(uri.scheme!="content") { selected.text="The picker returned an unsupported URI."; return }
        // The trusted system activity returned a one-time URI grant. Platform builds can
        // qualify a provider authority with an Android user ID.
        val authority=if(Build.VERSION.SDK_INT >= 37) Picker.AUTHORITY else android.provider.ContactsContract.AUTHORITY
        if(uri.authority?.substringAfterLast('@')!=authority) {
            selected.text="Unexpected picker provider: "+uri.authority
            return
        }
        val addresses=mutableListOf<String>()
        try {
            contentResolver.query(uri,arrayOf(Data.MIMETYPE,Data.DATA1),null,null,null)?.use { c ->
                while(c.moveToNext()) if(c.getString(0)==Email.CONTENT_ITEM_TYPE) addresses.add(c.getString(1))
            }
        } catch (_: SecurityException) {
            email=null
            selected.text="The contact picker did not grant access to the selected email."
            return
        }
        email=addresses.singleOrNull()
        selected.text=email ?: "Choose a single email address."
    }
}
