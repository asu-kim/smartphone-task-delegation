package org.example.calendar.helper
import android.app.Service
import android.content.Intent
import android.os.Bundle
import org.example.calendar.*
import org.json.JSONObject

class HelperService : Service() {
    override fun onBind(intent:Intent)=object:IHelper.Stub(){
        override fun offer(task:String) {
            Apps.requireCaller(this@HelperService,Apps.ASSISTANT)
            check(getSharedPreferences("inbox",0).edit().putString("task",task).remove("reply").commit())
        }
    }
}
class HelperActivity : Screen() {
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        title("Scheduling helper","Receives one meeting time, never your calendar.")
        val inbox=getSharedPreferences("inbox",0)
        val task=inbox.getString("task","")!!
        chip(if(task.isEmpty()) "Waiting for a task from the assistant." else "Task received from the scheduling assistant.")
        var result: android.widget.TextView? = null
        card("Selected time") {
            result=line(inbox.getString("reply","Waiting for the selected slot.")!!,24)
        }
        val output=result!!
        output.typeface=android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)
        footer {
            button("Receive selected slot",Style.PRIMARY) {
                output.text="Contacting the broker…"
                runAction(output) {
                    check(task.isNotEmpty()) { "No task received" }
                    val payload=Peer(this).receive(task)
                    val reply=JSONObject(payload)
                    val description=if(reply.has("slot")) {
                        val slot=reply.getString("slot")
                        if(slot=="none") "No slot available" else "Slot received · $slot UTC"
                    } else "Broker declined · "+reply.getString("denied")
                    inbox.edit().putString("reply",description).apply()
                    description
                }
            }
        }
    }
}
