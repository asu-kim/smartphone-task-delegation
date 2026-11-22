package org.example.calendar.broker
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.TextView
import org.example.calendar.*

class BrokerActivity : Screen() {
    private lateinit var status: TextView
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        title("Calendar broker")
        line("Synthetic calendar · 15 March 2027 · UTC")
        status=line("The demo fixture has a meeting at 10:00 and another at 14:00.")
        button("Prepare demo calendar") {
            if (checkSelfPermission(Manifest.permission.WRITE_CALENDAR)!=PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR),1)
            else seed()
        }
        button("Open scheduling assistant") { startActivity(Apps.intent(Apps.ASSISTANT,"MainActivity")) }
    }
    private fun seed() = runAction(status) { StudyCalendar(this).seed(5); "Verified · 10:00 busy · 11:00 free · 14:00 busy" }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code,permissions,results)
        if (code==1 && results.isNotEmpty() && results.all { it==PackageManager.PERMISSION_GRANTED }) seed()
    }
}

class ApprovalActivity : Screen() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (callingPackage!=Apps.ASSISTANT || packageManager.checkSignatures(Apps.ASSISTANT,packageName)!=PackageManager.SIGNATURE_MATCH) {
            finish(); return
        }
        val mode=Interface.mode(this)
        val ttl=Interface.ttl(this)
        title("Approve meeting times")
        line("Scheduling helper · cal.helper")
        line("Monday, 15 March 2027 · UTC")
        line("10:00–10:30\n11:00–11:30\n14:00–14:30",24)
        val scope=when(mode) { "events"->"selected slot and matching event rows"; "busy"->"selected slot and free/busy vector"; else->"selected slot" }
        line("First available in the order shown. One use within ${ttl/1000} seconds. The helper receives the $scope.")
        val error=line("")
        button("Approve one use") {
            try {
                val expiry=System.currentTimeMillis()+ttl
                val task=Tasks.get(this).approve(expiry,mode)
                setResult(RESULT_OK,Intent().putExtra("task",task).putExtra("expiry",expiry)); finish()
            } catch (e: Exception) { error.text=e.message }
        }
        button("Decline") { setResult(RESULT_CANCELED); finish() }
    }
}
