package com.sp.dialer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.sin

/** Helpers for the frosted-glass look, in light and dark. */
object Ui {
    val green: Int = Color.parseColor("#1A9D57")

    fun ink(c: Context): Int = Color.parseColor(if (Theme.isDark(c)) "#F5F5F7" else "#1D1D1F")
    fun muted(c: Context): Int = Color.parseColor(if (Theme.isDark(c)) "#A6ACB9" else "#5F6573")
    fun hint(c: Context): Int = Color.parseColor(if (Theme.isDark(c)) "#7C8394" else "#9AA3B2")
    fun danger(c: Context): Int = Color.parseColor(if (Theme.isDark(c)) "#FF6B60" else "#C0362C")
    fun accent(c: Context): Int = Color.parseColor(if (Theme.isDark(c)) "#4ADE80" else "#1A9D57")
    fun base(c: Context): Int = Color.parseColor(if (Theme.isDark(c)) "#0B1020" else "#EEF1FF")

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    /** Translucent "glass" with a bright edge. */
    fun glass(c: Context, radiusDp: Int, strong: Boolean = false): GradientDrawable {
        val dark = Theme.isDark(c)
        val colors = if (dark) {
            if (strong) intArrayOf(Color.parseColor("#3DFFFFFF"), Color.parseColor("#26FFFFFF"))
            else intArrayOf(Color.parseColor("#26FFFFFF"), Color.parseColor("#12FFFFFF"))
        } else {
            if (strong) intArrayOf(Color.parseColor("#B8FFFFFF"), Color.parseColor("#85FFFFFF"))
            else intArrayOf(Color.parseColor("#6BFFFFFF"), Color.parseColor("#36FFFFFF"))
        }
        val d = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors)
        d.cornerRadius = dp(c, radiusDp).toFloat()
        d.setStroke(dp(c, 1), Color.parseColor(if (dark) "#33FFFFFF" else "#A6FFFFFF"))
        return d
    }

    /** Green tinted glass for the main action. */
    fun greenGlass(c: Context, radiusDp: Int): GradientDrawable {
        val d = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#F234C774"), Color.parseColor("#F21A9D57"))
        )
        d.cornerRadius = dp(c, radiusDp).toFloat()
        d.setStroke(dp(c, 1), Color.parseColor("#99FFFFFF"))
        return d
    }

    /** Buttons shrink a little while pressed, like iOS. */
    fun pressable(v: View) {
        v.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
    }

    fun label(c: Context, text: String, sizeSp: Float, color: Int, bold: Boolean = false, topDp: Int = 0): TextView {
        val tv = TextView(c)
        tv.text = text
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        tv.setTextColor(color)
        tv.typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.create("sans-serif", Typeface.NORMAL)
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        lp.topMargin = dp(c, topDp)
        tv.layoutParams = lp
        return tv
    }

    /** A frosted glass card added to [parent]. */
    fun card(c: Context, parent: LinearLayout, topDp: Int = 14): LinearLayout {
        val card = LinearLayout(c)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 18))
        card.background = glass(c, 24)
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        lp.topMargin = dp(c, topDp)
        card.layoutParams = lp
        parent.addView(card)
        return card
    }

    /** kind: 0 = green main button, 1 = glass button, 2 = red text button. */
    fun button(c: Context, text: String, kind: Int, onClick: () -> Unit): Button {
        val b = Button(c)
        b.text = text
        b.isAllCaps = false
        b.stateListAnimator = null
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        b.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        when (kind) {
            0 -> {
                b.setTextColor(Color.WHITE)
                b.background = greenGlass(c, 20)
            }
            1 -> {
                b.setTextColor(ink(c))
                b.background = glass(c, 20, true)
            }
            else -> {
                b.setTextColor(danger(c))
                b.background = glass(c, 20)
            }
        }
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, dp(c, 52))
        lp.topMargin = dp(c, 12)
        b.layoutParams = lp
        b.setOnClickListener { onClick() }
        pressable(b)
        return b
    }

    /** A small glass pill with text. */
    fun chip(c: Context, text: String, color: Int): TextView {
        val tv = TextView(c)
        tv.text = text
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        tv.setTextColor(color)
        tv.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6))
        tv.background = glass(c, 16, true)
        return tv
    }

    /** A number tile for the report. */
    fun tile(c: Context, value: String, caption: String): LinearLayout {
        val t = LinearLayout(c)
        t.orientation = LinearLayout.VERTICAL
        t.gravity = Gravity.CENTER
        t.setPadding(dp(c, 8), dp(c, 12), dp(c, 8), dp(c, 12))
        t.background = glass(c, 18, true)
        val num = label(c, value, 28f, ink(c), true)
        num.gravity = Gravity.CENTER
        val cap = label(c, caption, 12f, muted(c))
        cap.gravity = Gravity.CENTER
        t.addView(num)
        t.addView(cap)
        return t
    }

    /** A text box with a glass look. */
    fun input(c: Context, hintText: String, password: Boolean = false): EditText {
        val e = EditText(c)
        e.hint = hintText
        e.inputType = if (password) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        e.setTextColor(ink(c))
        e.setHintTextColor(hint(c))
        e.setSingleLine(true)
        e.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14))
        e.background = glass(c, 18, true)
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        lp.topMargin = dp(c, 12)
        e.layoutParams = lp
        return e
    }

    /** A row of options (like iOS segmented control). Tapping calls [onSelect] with the index. */
    fun segmented(c: Context, labels: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(c)
        row.orientation = LinearLayout.HORIZONTAL
        for (i in labels.indices) {
            val b = Button(c)
            b.text = labels[i]
            b.isAllCaps = false
            b.stateListAnimator = null
            b.setPadding(0, 0, 0, 0)
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            b.setTextColor(if (i == selected) ink(c) else muted(c))
            b.background = glass(c, 16, i == selected)
            val lp = LinearLayout.LayoutParams(0, dp(c, 40), 1f)
            if (i > 0) lp.leftMargin = dp(c, 6)
            b.layoutParams = lp
            b.setOnClickListener { onSelect(i) }
            pressable(b)
            row.addView(b)
        }
        return row
    }
}

/** Slowly moving pastel blobs behind everything (liquid gradient mesh), in light and dark. */
class MeshBackground(context: Context) : View(context) {

    private class Blob(
        val light: Int, val dark: Int,
        val cyclesX: Int, val cyclesY: Int,
        val phaseX: Float, val phaseY: Float,
        val size: Float
    )

    private val blobs = listOf(
        Blob(Color.parseColor("#9CC3FF"), Color.parseColor("#B33B5BDB"), 1, 2, 0.00f, 0.10f, 0.80f),
        Blob(Color.parseColor("#C6B2FF"), Color.parseColor("#B37048E8"), 2, 1, 0.35f, 0.55f, 0.75f),
        Blob(Color.parseColor("#FFCFB4"), Color.parseColor("#99B3541E"), 1, 1, 0.70f, 0.30f, 0.70f),
        Blob(Color.parseColor("#FFB9DC"), Color.parseColor("#999C36B5"), 2, 2, 0.15f, 0.80f, 0.60f)
    )
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lightShaders: List<RadialGradient> = emptyList()
    private var darkShaders: List<RadialGradient> = emptyList()
    private var radii: List<Float> = emptyList()
    private var t = 0f

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 26000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            t = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val baseSize = max(w, h).toFloat()
        radii = blobs.map { it.size * baseSize * 0.7f }
        lightShaders = blobs.mapIndexed { i, b ->
            RadialGradient(0f, 0f, radii[i], b.light, b.light and 0x00FFFFFF, Shader.TileMode.CLAMP)
        }
        darkShaders = blobs.mapIndexed { i, b ->
            RadialGradient(0f, 0f, radii[i], b.dark, b.dark and 0x00FFFFFF, Shader.TileMode.CLAMP)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val dark = Theme.isDark(context)
        canvas.drawColor(Ui.base(context))
        val list = if (dark) darkShaders else lightShaders
        val w = width.toFloat()
        val h = height.toFloat()
        val twoPi = (2.0 * Math.PI).toFloat()
        for (i in blobs.indices) {
            if (i >= list.size) break
            val b = blobs[i]
            val cx = w * (0.5f + 0.38f * sin(twoPi * (t * b.cyclesX + b.phaseX)))
            val cy = h * (0.5f + 0.38f * sin(twoPi * (t * b.cyclesY + b.phaseY)))
            paint.shader = list[i]
            canvas.save()
            canvas.translate(cx, cy)
            canvas.drawCircle(0f, 0f, radii[i], paint)
            canvas.restore()
        }
    }
}
