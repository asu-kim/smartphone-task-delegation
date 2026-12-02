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
        title("Calendar broker","Keeps your calendar on this phone and releases only what you approve.")
        chip("Synthetic calendar · 15 March 2027 · UTC")
        status=status("The demo fixture has a meeting at 10:00 and another at 14:00.")
        card("Set up a calendar","Pick the scenario you want to try.") {
            button("Prepare demo calendar") {
                if (checkSelfPermission(Manifest.permission.WRITE_CALENDAR)!=PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR),1)
                else seed()
            }
            caption("Helper demo · 15 March 2027")
            button("Prepare office calendar") { runAction(status) { StudyCalendar(this,true).seed(5); "Office fixture ready · 12 April 2027 UTC" } }
            caption("Office agent · 12 April 2027")
        }
        footer {
            button("Open scheduling assistant",Style.PRIMARY) { startActivity(Apps.intent(Apps.ASSISTANT,"MainActivity")) }
        }
    }
    private fun seed() = runAction(status) { StudyCalendar(this).seed(5); "Verified · 10:00 busy · 11:00 free · 14:00 busy" }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code,permissions,results)
        if (code==1 && results.isNotEmpty() && results.all { it==PackageManager.PERMISSION_GRANTED }) seed()
    }
}
