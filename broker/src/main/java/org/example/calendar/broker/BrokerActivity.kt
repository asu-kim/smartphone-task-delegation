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
        button("Prepare office calendar") { runAction(status) { StudyCalendar(this,true).seed(5); "Office fixture ready · 12 April 2027 UTC" } }
        button("Open scheduling assistant") { startActivity(Apps.intent(Apps.ASSISTANT,"MainActivity")) }
    }
    private fun seed() = runAction(status) { StudyCalendar(this).seed(5); "Verified · 10:00 busy · 11:00 free · 14:00 busy" }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code,permissions,results)
        if (code==1 && results.isNotEmpty() && results.all { it==PackageManager.PERMISSION_GRANTED }) seed()
    }
}
