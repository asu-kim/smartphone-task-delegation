package org.example.calendar

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.*
import java.util.concurrent.Executors

/**
 * Shared look for the assistant, broker and helper screens.
 *
 * Study automation locates controls by their exact text, so helpers here never rewrite the
 * text passed by a screen. Use [footer] for actions that must stay visible without scrolling.
 */
/** Button emphasis: one PRIMARY action per step, DANGER for cancellations. */
enum class Style { PRIMARY, SECONDARY, DANGER, QUIET }

open class Screen : Activity() {
    object Palette {
        val background = Color.rgb(244, 246, 246)
        val surface = Color.WHITE
        val outline = Color.rgb(222, 228, 228)
        val ink = Color.rgb(24, 47, 49)
        val muted = Color.rgb(92, 108, 110)
        val primary = Color.rgb(17, 107, 107)
        val primarySoft = Color.rgb(226, 241, 240)
        val danger = Color.rgb(179, 38, 30)
        val dangerSoft = Color.rgb(252, 235, 233)
        val success = Color.rgb(27, 110, 52)
        val successSoft = Color.rgb(228, 243, 231)
    }

    private lateinit var root: LinearLayout
    private lateinit var column: LinearLayout
    private lateinit var footerBar: LinearLayout
    /** Where [line], [button] and friends add views. */
    private var target: ViewGroup? = null
    protected val work = Executors.newSingleThreadExecutor()

    protected fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.decorView.setBackgroundColor(Palette.background)
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
        footerBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundColor(Palette.surface)
            elevation = dp(8).toFloat()
            visibility = View.GONE
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(column) }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(footerBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        // targetSdk 35 draws edge to edge; keep content clear of the status, navigation and keyboard areas.
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        setContentView(root)
        target = column
    }

    private fun add(view: View, params: ViewGroup.LayoutParams? = null) {
        val parent = target ?: column
        if (params == null) parent.addView(view) else parent.addView(view, params)
    }

    private fun rounded(fill: Int, radius: Int = 12, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    protected fun addControl(view: View) {
        if (view is EditText) {
            view.background = rounded(Palette.background, 12, Palette.outline)
            view.setPadding(dp(14), dp(12), dp(14), dp(12))
            view.textSize = 16f
            view.setTextColor(Palette.ink)
            view.setHintTextColor(Palette.muted)
            add(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(4); bottomMargin = dp(4) })
        } else add(view)
    }

    /** Large screen heading with an optional one-line explanation. */
    fun title(text: String, subtitle: String? = null): TextView {
        val heading = TextView(this).apply {
            this.text = text; textSize = 28f; setTextColor(Palette.ink)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(4), dp(16), dp(4), if (subtitle == null) dp(12) else dp(2))
        }
        column.addView(heading)
        if (subtitle != null) column.addView(TextView(this).apply {
            this.text = subtitle; textSize = 16f; setTextColor(Palette.muted)
            setPadding(dp(4), 0, dp(4), dp(12))
        })
        return heading
    }

    fun line(text: String, size: Int = 16) = TextView(this).also {
        it.text = text; it.textSize = size.toFloat(); it.setTextColor(Palette.ink)
        it.setLineSpacing(0f, 1.15f)
        it.setPadding(0, dp(4), 0, dp(4)); add(it)
    }

    /** Secondary explanatory text. */
    fun caption(text: String) = line(text, 14).also { it.setTextColor(Palette.muted) }

    /** A small uppercase label that introduces a group of controls. */
    fun label(text: String) = TextView(this).also {
        it.text = text.uppercase(); it.textSize = 12f; it.letterSpacing = 0.08f; it.setTextColor(Palette.muted)
        it.typeface = Typeface.DEFAULT_BOLD
        it.setPadding(0, dp(12), 0, dp(4)); add(it)
    }

    /** Rounded pill, e.g. for an identity or a date. */
    fun chip(text: String) = TextView(this).also {
        it.text = text; it.textSize = 13f; it.setTextColor(Palette.primary)
        it.background = rounded(Palette.primarySoft, 16)
        it.setPadding(dp(12), dp(6), dp(12), dp(6))
        add(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(4); bottomMargin = dp(4) })
    }

    /** Numbered step heading inside a card. */
    fun step(number: Int, text: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(4))
        }
        row.addView(TextView(this).apply {
            this.text = number.toString(); textSize = 13f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Palette.primary) }
        }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { rightMargin = dp(10) })
        row.addView(TextView(this).apply {
            this.text = text; textSize = 16f; setTextColor(Palette.ink)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        add(row)
    }

    /**
     * Status banner. Its colour follows the message, so success, failure and progress are
     * distinguishable at a glance. The text itself is left exactly as set.
     */
    fun status(text: String, size: Int = 16): TextView {
        val view = TextView(this)
        view.textSize = size.toFloat()
        view.setLineSpacing(0f, 1.15f)
        view.setPadding(dp(16), dp(14), dp(16), dp(14))
        fun tint(value: CharSequence) {
            val t = value.toString().lowercase()
            val (fill, ink) = when {
                listOf("fail", "declin", "denied", "unavailable", "error", "pending.", "no slot", "select one", "unexpected", "unsupported", "did not")
                    .any { it in t } -> Palette.dangerSoft to Palette.danger
                listOf("approved", "verified", "received", "acknowledged", "on file", "fixture ready")
                    .any { it in t } -> Palette.successSoft to Palette.success
                else -> Palette.primarySoft to Palette.ink
            }
            view.background = rounded(fill, 12); view.setTextColor(ink)
        }
        view.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { tint(s ?: "") }
        })
        view.text = text
        tint(text)
        add(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(6); bottomMargin = dp(6) })
        return view
    }

    /** White rounded card. Views added inside [content] land in the card. */
    fun card(heading: String? = null, note: String? = null, content: () -> Unit): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Palette.surface, 16, Palette.outline)
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        add(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(8); bottomMargin = dp(8) })
        inside(box) {
            if (heading != null) TextView(this).also {
                it.text = heading; it.textSize = 18f; it.setTextColor(Palette.ink)
                it.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); add(it)
            }
            if (note != null) caption(note)
            content()
        }
        return box
    }

    /** Section that starts closed; tapping its heading shows the contents. Returns a function that opens it. */
    fun expandable(heading: String, content: () -> Unit): () -> Unit {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val toggle = TextView(this).apply {
            text = "▸  $heading"; textSize = 15f; setTextColor(Palette.muted)
            setPadding(dp(4), dp(14), dp(4), dp(14))
            isClickable = true
        }
        fun show(open: Boolean) {
            body.visibility = if (open) View.VISIBLE else View.GONE
            toggle.text = (if (open) "▾  " else "▸  ") + heading
        }
        toggle.setOnClickListener { show(body.visibility != View.VISIBLE) }
        add(toggle); add(body)
        inside(body, content)
        return { show(true) }
    }

    /** Actions pinned below the scrolling content, always visible. */
    fun footer(content: () -> Unit) { footerBar.visibility = View.VISIBLE; inside(footerBar, content) }

    /** Places views side by side with equal width. */
    fun row(content: () -> Unit): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        add(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        inside(box, content)
        for (i in 0 until box.childCount) box.getChildAt(i).layoutParams =
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) leftMargin = dp(6); if (i < box.childCount - 1) rightMargin = dp(6)
                topMargin = dp(4); bottomMargin = dp(4)
            }
        return box
    }

    fun inside(parent: ViewGroup, content: () -> Unit) {
        val previous = target
        target = parent
        try { content() } finally { target = previous }
    }

    fun button(text: String, style: Style = Style.SECONDARY, action: () -> Unit) = Button(this).also {
        it.text = text; it.isAllCaps = false; it.textSize = 16f
        it.stateListAnimator = null; it.minHeight = dp(52); it.minimumHeight = dp(52)
        it.setPadding(dp(16), dp(10), dp(16), dp(10))
        val (fill, ink, stroke) = when (style) {
            Style.PRIMARY -> Triple(Palette.primary, Color.WHITE, null)
            Style.SECONDARY -> Triple(Palette.surface, Palette.primary, Palette.outline)
            Style.DANGER -> Triple(Palette.surface, Palette.danger, Palette.outline)
            Style.QUIET -> Triple(Color.TRANSPARENT, Palette.primary, null)
        }
        it.setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(Palette.muted, ink)))
        if (style == Style.PRIMARY || style == Style.SECONDARY) it.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val shape = rounded(fill, 14, stroke)
        val ripple = if (style == Style.PRIMARY) Color.argb(60, 255, 255, 255) else Color.argb(30, 17, 107, 107)
        it.background = RippleDrawable(ColorStateList.valueOf(ripple), shape, rounded(Color.BLACK, 14))
        it.setOnClickListener { action() }
        add(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(4); bottomMargin = dp(4) })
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
