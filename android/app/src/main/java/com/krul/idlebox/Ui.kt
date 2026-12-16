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

/** Um visual do app. Os mesmos 9 da versão de PC. */
class Tema(
    val id: String, val nome: String, val desc: String,
    bg: String, surface: String, surface2: String, surface3: String, line: String, line2: String,
    text: String, text2: String, muted: String, accent: String, onAccent: String,
    ok: String = "#22C55E", warn: String = "#F59E0B", bad: String = "#EF4444",
    /** multiplica o arredondamento dos cantos (0 = quadrado) */
    val radius: Float = 1f,
    val font: Typeface = Typeface.DEFAULT,
    val light: Boolean = false,
    /** abas das contas embaixo da tela */
    val dock: Boolean = false,
    /** a conta escolhida fica grande na grade */
    val bento: Boolean = false,
    /** abas com quadradinho colorido e a inicial da conta */
    val avatars: Boolean = false,
    val gap: Int = 6,
) {
    val bg = Color.parseColor(bg); val surface = Color.parseColor(surface); val surface2 = Color.parseColor(surface2)
    val surface3 = Color.parseColor(surface3); val line = Color.parseColor(line); val line2 = Color.parseColor(line2)
    val text = Color.parseColor(text); val text2 = Color.parseColor(text2); val muted = Color.parseColor(muted)
    val accent = Color.parseColor(accent); val onAccent = Color.parseColor(onAccent)
    val ok = Color.parseColor(ok); val warn = Color.parseColor(warn); val bad = Color.parseColor(bad)
}

object Temas {
    val lista = listOf(
        Tema("neon", "Neon", "Azul-noite e ciano, contas com ícone", "#0A0D1C", "#0E1430", "#141B3A", "#1C2550", "#21788CDC", "#388CA0F0",
            "#E6ECFF", "#A9B3D8", "#6F7AA6", "#22D3EE", "#06202A", ok = "#3DDC84", warn = "#FFB020", radius = 1.2f, avatars = true, gap = 8),
        Tema("comando", "Barra de comando", "Âmbar, cantos retos, quadros colados", "#121212", "#1A1A1A", "#202020", "#2A2A2A", "#2A2A2A", "#383838",
            "#E8E2D6", "#B9B1A2", "#7D7668", "#FFB347", "#1A1208", ok = "#3DDC84", radius = 0.15f, gap = 1),
        Tema("claro", "Claro", "Fundo claro, verde, cartões soltos", "#F3F4F1", "#FFFFFF", "#F4F5F2", "#E9EBE6", "#12000000", "#21000000",
            "#1F2A24", "#4D5850", "#7D877F", "#16A34A", "#FFFFFF", ok = "#16A34A", warn = "#D97706", bad = "#DC2626", radius = 1.3f, light = true, gap = 10),
        Tema("taverna", "Taverna RPG", "Madeira escura, dourado, molduras", "#120D09", "#1C150E", "#261C12", "#33261A", "#3D2F1C", "#6B5228",
            "#EADCC0", "#C9B796", "#9A8762", "#E3B558", "#1B1208", ok = "#7CC46A", radius = 0.5f, font = Typeface.SERIF, gap = 8),
        Tema("terminal", "Terminal", "Verde fósforo, letra de código", "#050805", "#050805", "#0B140B", "#123012", "#1F5E1F", "#2C7A2C",
            "#C8FFC8", "#9DFF9D", "#4F9F4F", "#9DFF9D", "#041004", ok = "#9DFF9D", warn = "#FFD75E", bad = "#FF6B6B", radius = 0f, font = Typeface.MONOSPACE, gap = 4),
        Tema("dock", "Dock", "Contas num dock embaixo, coral", "#141017", "#211820", "#2A1D24", "#36262E", "#17FFFFFF", "#29FFFFFF",
            "#FBEEE6", "#D6C1B6", "#9C857B", "#FF8A65", "#2A120A", radius = 1.6f, dock = true, avatars = true, gap = 10),
        Tema("cyber", "Cyberpunk", "Amarelo e preto, cantos cortados", "#0B0B0D", "#111114", "#1C1C20", "#27272D", "#222228", "#34343C",
            "#F2F2F2", "#C2C2C8", "#85858F", "#FCEE0A", "#0B0B0D", ok = "#00F0A0", warn = "#FF2A6D", radius = 0f, gap = 6),
        Tema("pixel", "Pixel retrô", "Cara de 8-bit, bordas pixeladas", "#5C94FC", "#FFFFFF", "#EEF3FF", "#DFE8FF", "#FF000000", "#FF000000",
            "#000000", "#1D1D1D", "#5A5A5A", "#E40058", "#FFFFFF", ok = "#00A800", warn = "#F8B800", bad = "#E40058", radius = 0f,
            font = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), light = true, gap = 10),
        Tema("bento", "Bento", "A conta escolhida fica grande", "#0F1720", "#16222D", "#1B2A37", "#22354A", "#20303E", "#2B4054",
            "#E2ECF0", "#B0C2CD", "#7E95A4", "#2DD4BF", "#04201C", radius = 1.3f, bento = true, gap = 8),
    )
    var atual: Tema = lista[0]
        private set
    fun de(id: String?): Tema = lista.firstOrNull { it.id == id } ?: lista[0]
    fun usar(id: String?) { atual = de(id) }
}

/** Cores do tema em uso. */
object C {
    private val t get() = Temas.atual
    val BG get() = t.bg
    val SURFACE get() = t.surface
    val SURFACE2 get() = t.surface2
    val SURFACE3 get() = t.surface3
    val LINE get() = t.line
    val LINE2 get() = t.line2
    val TEXT get() = t.text
    val TEXT2 get() = t.text2
    val MUTED get() = t.muted
    val ACCENT get() = t.accent
    val ON_ACCENT get() = t.onAccent
    val ACCENT_SOFT get() = (t.accent and 0x00FFFFFF) or 0x26000000
    val ACCENT_LINE get() = (t.accent and 0x00FFFFFF) or 0x8C000000.toInt()
    val ORANGE = Color.parseColor("#F97316")
    val OK get() = t.ok
    val WARN get() = t.warn
    val BAD get() = t.bad
    /** texto vermelho de erro, legível no claro e no escuro */
    val BAD_TEXT get() = if (t.light) t.bad else Color.parseColor("#FCA5A5")
    val WARN_TEXT get() = if (t.light) Color.parseColor("#B45309") else Color.parseColor("#FCD34D")
    val GAME_BG get() = if (t.light) Color.parseColor("#E9EBE6") else Color.BLACK
}

fun Context.dp(v: Number): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
fun View.dp(v: Number): Int = context.dp(v)

fun bg(color: Int, radiusDp: Float, ctx: Context, stroke: Int = 0, strokeDp: Float = 1f): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = ctx.dp(radiusDp * Temas.atual.radius).toFloat()
        if (stroke != 0) setStroke(ctx.dp(strokeDp).coerceAtLeast(1), stroke)
    }

fun ripple(content: GradientDrawable): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(if (Temas.atual.light) Color.parseColor("#1A000000") else Color.parseColor("#22FFFFFF")), content, null)

fun Context.text(s: CharSequence, sizeSp: Float = 13f, color: Int = C.TEXT, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = I18n.tr(s)
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        typeface = if (bold) Typeface.create(Temas.atual.font, Typeface.BOLD) else Temas.atual.font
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
        val stroke = if (primary) 0 else if (danger) (C.BAD and 0x00FFFFFF) or 0x47000000 else C.LINE2
        background = ripple(bg(fill, 10f, context, stroke))
        val fg = if (primary) C.ON_ACCENT else if (danger) C.BAD_TEXT else C.TEXT
        if (res != null) addView(icon(res, fg, 16).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8) })
        addView(text(label, 13f, fg))
        setOnClickListener { onClick() }
    }

/** Botão liga/desliga com a cor do tema (o padrão do Android é roxo). */
fun Context.themedSwitch(checked: Boolean): android.widget.Switch = android.widget.Switch(this).apply {
    isChecked = checked
    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
    thumbTintList = ColorStateList(states, intArrayOf(C.ACCENT, if (Temas.atual.light) Color.WHITE else Color.parseColor("#C9CCD6")))
    trackTintList = ColorStateList(states, intArrayOf((C.ACCENT and 0x00FFFFFF) or 0x80000000.toInt(), (C.MUTED and 0x00FFFFFF) or 0x60000000))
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

/** Cores sólidas pros quadradinhos das contas (sem gradiente). */
val AVATAR_CORES = intArrayOf(
    Color.parseColor("#2FC4A4"), Color.parseColor("#6D8FF2"), Color.parseColor("#E0708F"), Color.parseColor("#D9B443"),
    Color.parseColor("#9A7BEA"), Color.parseColor("#4CB3E6"),
)
fun corDe(chave: String): Int = AVATAR_CORES[Math.floorMod(chave.hashCode(), AVATAR_CORES.size)]

/** Quadradinho com a inicial (no lugar do ícone do site). */
fun Context.avatar(label: String, sizeDp: Int = 22, cor: Int = C.SURFACE3, fg: Int = C.TEXT): TextView =
    TextView(this).apply {
        text = label.take(1).uppercase()
        setTextColor(fg)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeDp * 0.45f)
        typeface = Typeface.create(Temas.atual.font, Typeface.BOLD)
        includeFontPadding = false
        gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(cor); cornerRadius = dp(sizeDp * 0.28f * Temas.atual.radius.coerceAtMost(1.2f)).toFloat() }
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

/** Iniciais da conta: "Conta 2" -> "2", "Principal" -> "PR". */
fun iniciais(nome: String): String =
    (Regex("\\d+$").find(nome)?.value ?: nome.replace(Regex("\\s+"), "").take(2)).uppercase()

fun Context.dot(color: Int, sizeDp: Int = 8): View = View(this).apply {
    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}
