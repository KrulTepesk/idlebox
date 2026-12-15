package com.krul.idlebox

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Paleta igual à versão de PC. */
object C {
    val BG = Color.parseColor("#0B0C10")
    val SURFACE = Color.parseColor("#121419")
    val SURFACE2 = Color.parseColor("#181B22")
    val SURFACE3 = Color.parseColor("#1F232C")
    val LINE = Color.parseColor("#1AFFFFFF")
    val LINE2 = Color.parseColor("#26FFFFFF")
    val TEXT = Color.parseColor("#ECEEF3")
    val TEXT2 = Color.parseColor("#A4AAB7")
    val MUTED = Color.parseColor("#6C7282")
    val ACCENT = Color.parseColor("#8B5CF6")
    val ACCENT_SOFT = Color.parseColor("#248B5CF6")
    val ORANGE = Color.parseColor("#F97316")
    val OK = Color.parseColor("#22C55E")
    val WARN = Color.parseColor("#F59E0B")
    val BAD = Color.parseColor("#EF4444")
}

fun Context.dp(v: Number): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
fun View.dp(v: Number): Int = context.dp(v)

fun bg(color: Int, radiusDp: Float, ctx: Context, stroke: Int = 0, strokeDp: Float = 1f): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = ctx.dp(radiusDp).toFloat()
        if (stroke != 0) setStroke(ctx.dp(strokeDp).coerceAtLeast(1), stroke)
    }

fun ripple(content: GradientDrawable): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(Color.parseColor("#22FFFFFF")), content, null)

fun Context.text(s: CharSequence, sizeSp: Float = 13f, color: Int = C.TEXT, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = s
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        includeFontPadding = false
    }

fun Context.icon(res: Int, color: Int = C.TEXT2, sizeDp: Int = 18): ImageView =
    ImageView(this).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(color)
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

/** Botão só de ícone (área de toque de 40dp). */
fun Context.iconButton(res: Int, desc: String, color: Int = C.TEXT2, sizeDp: Int = 36, iconDp: Int = 18, onClick: () -> Unit): FrameLayout =
    FrameLayout(this).apply {
        contentDescription = desc
        background = ripple(bg(Color.TRANSPARENT, 8f, context))
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        addView(ImageView(context).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(color)
        }, FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER))
        setOnClickListener { onClick() }
    }

fun FrameLayout.setIcon(res: Int, color: Int) {
    (getChildAt(0) as? ImageView)?.apply { setImageResource(res); imageTintList = ColorStateList.valueOf(color) }
}

fun Context.pillButton(label: String, res: Int?, primary: Boolean = false, danger: Boolean = false, onClick: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(14), 0, dp(14), 0)
        minimumHeight = dp(40)
        val fill = if (primary) C.ACCENT else Color.TRANSPARENT
        val stroke = if (primary) 0 else if (danger) Color.parseColor("#47EF4444") else C.LINE2
        background = ripple(bg(fill, 10f, context, stroke))
        val fg = if (primary) Color.WHITE else if (danger) Color.parseColor("#FCA5A5") else C.TEXT
        if (res != null) addView(icon(res, fg, 16).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8) })
        addView(text(label, 13f, fg))
        setOnClickListener { onClick() }
    }

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun fmtMB(mb: Double): String =
    if (mb >= 1024) String.format(java.util.Locale("pt", "BR"), "%.1f GB", mb / 1024) else "${mb.toInt()} MB"

fun fmtDur(ms: Long): String {
    val s = ms / 1000; val h = s / 3600; val m = (s % 3600) / 60
    return if (h > 0) "$h h $m min" else if (m > 0) "$m min" else "${s % 60} s"
}

/** Bolinha com a inicial (no lugar do ícone do site). */
fun Context.avatar(label: String, sizeDp: Int = 22): TextView =
    text(label.take(1).uppercase(), (sizeDp * 0.45f), Color.WHITE, true).apply {
        gravity = Gravity.CENTER
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(C.ORANGE, C.ACCENT)).apply { cornerRadius = dp(sizeDp * 0.28f).toFloat() }
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

fun Context.dot(color: Int, sizeDp: Int = 8): View = View(this).apply {
    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}
