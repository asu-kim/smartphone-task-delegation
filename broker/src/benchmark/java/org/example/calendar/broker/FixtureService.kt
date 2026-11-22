package org.example.calendar.broker
import android.app.Service
import android.content.Intent
import org.example.calendar.*

class FixtureService : Service() {
    override fun onBind(intent: Intent) = object : IFixture.Stub() {
        override fun configure(mask: Int, mode: String, ttlMillis: Long): String {
            Apps.requireCaller(this@FixtureService,Apps.ASSISTANT)
            require(mode in listOf("events","busy","slot") && ttlMillis in 100L..600000L)
            val state=StudyCalendar(this@FixtureService).seed(mask)
            check(getSharedPreferences("fixture",0).edit().putString("mode",mode).putLong("ttl",ttlMillis).commit())
            return state.joinToString("") { if (it) "1" else "0" }
        }
    }
}
