package org.example.calendar

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.*
import java.util.concurrent.Executors

open class Screen : Activity() {
    private lateinit var column: LinearLayout
    protected val work = Executors.newSingleThreadExecutor()
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad*2, pad, pad)
        }
        setContentView(ScrollView(this).apply { addView(column) })
    }
    protected fun addControl(view: View) { column.addView(view) }
    fun title(text: String) { line(text, 30).setTypeface(null, Typeface.BOLD) }
    fun line(text: String, size: Int = 18) = TextView(this).also {
        it.text = text; it.textSize = size.toFloat(); it.setTextColor(Color.rgb(24, 47, 49))
        it.setPadding(0, 12, 0, 12); column.addView(it)
    }
    fun button(text: String, action: () -> Unit) = Button(this).also {
        it.text = text; it.isAllCaps = false; it.setOnClickListener { action() }; column.addView(it)
    }
    protected fun runAction(output: TextView, action: () -> String) {
        work.execute {
            val result = try { action() } catch (e: Exception) {
                "Request failed · " + generateSequence<Throwable>(e) { it.cause }.last().message
            }
            runOnUiThread { output.text = result }
        }
    }
}
