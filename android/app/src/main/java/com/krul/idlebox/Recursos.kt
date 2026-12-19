package com.krul.idlebox

import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.util.Log
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.util.Calendar

// Recursos da 0.6.x no Android: gatilhos de alerta, dados do jogo, cofre de logins, janela flutuante,
// agendador, arranjos, visual, idioma, "meu jogo não funciona" e exportar/importar.

const val REQ_EXPORT = 7101
const val REQ_IMPORT = 7102

/** Diálogo que traduz título, mensagem, itens e botões pro idioma escolhido. */
class Dlg(ctx: Context, theme: Int) : AlertDialog.Builder(ctx, theme) {
    override fun setTitle(title: CharSequence?): AlertDialog.Builder = super.setTitle(title?.let { I18n.tr(it) })
    override fun setMessage(message: CharSequence?): AlertDialog.Builder = super.setMessage(message?.let { I18n.tr(it) })
    override fun setItems(items: Array<out CharSequence>?, listener: DialogInterface.OnClickListener?): AlertDialog.Builder =
        super.setItems(items?.map { I18n.tr(it) }?.toTypedArray(), listener)
    override fun setPositiveButton(text: CharSequence?, listener: DialogInterface.OnClickListener?): AlertDialog.Builder =
        super.setPositiveButton(text?.let { I18n.tr(it) }, listener)
    override fun setNegativeButton(text: CharSequence?, listener: DialogInterface.OnClickListener?): AlertDialog.Builder =
        super.setNegativeButton(text?.let { I18n.tr(it) }, listener)
    override fun setNeutralButton(text: CharSequence?, listener: DialogInterface.OnClickListener?): AlertDialog.Builder =
        super.setNeutralButton(text?.let { I18n.tr(it) }, listener)
}

private fun MainActivity.testLog(msg: String) { if (isDebuggable()) Log.i("IdleBoxTest", msg) }

fun splitList(s: String): List<String> = s.split('\n', ',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
fun triggersOf(a: Account): List<String> = splitList(Store.game(a.gameId)?.triggers ?: "")
fun needsProbe(a: Account): Boolean =
    triggersOf(a).isNotEmpty() || (Store.game(a.gameId)?.fields?.isNotEmpty() == true) || (a.autoLogin && Cofre.has(a.id))

private fun hostOf(url: String): String = (Uri.parse(url).host ?: "").removePrefix("www.")

// ============================================================ depois de cada "cutucada" na página

private val uaChecked = mutableSetOf<String>()

fun MainActivity.handleProbeExtras(t: Tile, res: Probe) {
    val a = t.acc
    if (isDebuggable() && uaChecked.add(a.id)) {
        // teste: confere se a página enxerga um Chrome comum (sem "; wv" nem marca "Android WebView")
        t.evalText("JSON.stringify({u:navigator.userAgent,b:((navigator.userAgentData||{}).brands||[]).map(function(x){return x.brand}).join('|')})") {
            testLog("ua $it")
        }
    }
    val g = Store.game(a.gameId) ?: return
    val now = System.currentTimeMillis()
    for ((name, text) in res.fields) {
        val v = t.vals.getOrPut(name) { Valor() }
        v.text = text
        val n = Numeros.parse(text) ?: continue
        v.v = n
        v.hist.add(now to n)
        while (v.hist.isNotEmpty() && (now - v.hist[0].first > 7_200_000L || v.hist.size > 500)) v.hist.removeAt(0)
        testLog("campo $name=$text")
    }
    for (trig in res.triggers) {
        if (now - (t.trigLast[trig] ?: 0L) < 15 * 60_000L) continue // o mesmo aviso no máximo a cada 15 min
        t.trigLast[trig] = now
        Store.log(a, "apareceu na tela: \"$trig\"", "err")
        toast("${a.name}: \"$trig\"")
        Alerts.send(this, "${a.name}: \"$trig\"", "${g.name} · apareceu na tela às ${hhmm()}", shot = if (st.alertShot) capturar(t.webView) else null)
        testLog("gatilho $trig")
    }
    if (res.loginForm && a.autoLogin && Cofre.has(a.id) && now - t.lastFill > 120_000L) {
        t.lastFill = now
        fillLogin(t, submit = true, auto = true)
    }
}

/** "Ouro 12,3 mil · +4,1 mil/h" pro resumo. */
fun dataLine(a: Account, t: Tile?): String? {
    val f = Store.game(a.gameId)?.fields?.firstOrNull() ?: return null
    val v = t?.vals?.get(f.name) ?: return null
    val ph = Numeros.perHour(v.hist)
    return "${f.name} ${if (v.v != null) Numeros.fmt(v.v) else v.text}" + (if (ph != null) " · +${Numeros.fmt(ph)}/h" else "")
}

// ============================================================ dados do jogo

fun MainActivity.showGameData(a: Account) {
    val g = Store.game(a.gameId) ?: return
    val t = tiles[a.id]
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(6), dp(20), dp(8)) }
    if (g.fields.isEmpty()) {
        box.addView(text("Escolha um número na tela do jogo (ouro, nível, XP…) e o IdleBox mostra quanto sobe por hora.", 13.5f, C.TEXT2))
    }
    var d: AlertDialog? = null
    g.fields.toList().forEach { f ->
        val v = t?.vals?.get(f.name)
        val ph = v?.let { Numeros.perHour(it.hist) }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(8), dp(4))
            background = bg(C.BG, 10f, context, C.LINE)
        }
        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(f.name, 11.5f, C.MUTED))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.BOTTOM
                    addView(text(if (v == null) (if (t?.running == true) "lendo…" else "—") else if (v.v != null) Numeros.fmt(v.v) else v.text, 20f, C.TEXT, true))
                    if (ph != null) addView(text("+${Numeros.fmt(ph)}/h", 12.5f, C.OK, true).apply { setPadding(dp(8), 0, 0, dp(2)) })
                }.apply { setPadding(0, dp(4), 0, 0) })
            }, lp(0, WRAP, 1f))
            addView(iconButton(R.drawable.ic_x, "Parar de acompanhar", C.MUTED) {
                g.fields.remove(f); Store.save(); d?.dismiss(); showGameData(a)
            })
        })
        card.addView(Spark(this).apply { color = C.ACCENT; vals = v?.hist?.takeLast(120)?.map { it.second } ?: emptyList() }, lp(MATCH, dp(36)))
        box.addView(card, lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
    }
    if (t?.running == true) {
        box.addView(pillButton("Acompanhar um número da tela", R.drawable.ic_plus) { d?.dismiss(); addField(a) }, lp(MATCH, WRAP).apply { topMargin = dp(6) })
    }
    d = dialog().setTitle("Dados do jogo · ${a.name}").setView(ScrollView(this).apply { addView(box) }).setPositiveButton("Fechar", null).show()
}

fun MainActivity.addField(a: Account) {
    val (box, et) = field("Nome", "", "Ouro")
    dialog().setTitle("Acompanhar um número da tela")
        .setMessage("Dê um nome (ex.: Ouro, Nível, XP). Depois toque no número dentro do jogo. Vale pra todas as contas desse jogo.")
        .setView(form(box))
        .setNegativeButton("Cancelar", null)
        .setPositiveButton("Escolher na tela") { _, _ ->
            val name = et.text.toString().trim()
            if (name.isNotEmpty()) pickField(a, name)
        }.show()
}

/** Mostra a conta, injeta o marcador e espera a pessoa tocar no número (até 90 s). */
fun MainActivity.pickField(a: Account, name: String) {
    val g = Store.game(a.gameId) ?: return
    val t = tiles[a.id]?.takeIf { it.running } ?: return
    if (g.fields.any { it.name.equals(name, true) }) return toast("Já existe um dado com esse nome.")
    summaryOpen = false
    select(a.id)
    toast("Toque no número dentro da conta.")
    t.evalText(PICK_JS) { }
    var tries = 0
    val poll = object : Runnable {
        override fun run() {
            if (!t.running) return
            t.evalText("window.__idleboxPick||''", 3000) { raw ->
                when {
                    raw.isNullOrEmpty() -> if (++tries < 225) handler.postDelayed(this, 400) else t.evalText("window.__idleboxPickCancel&&window.__idleboxPickCancel()") { }
                    raw == "cancel" -> toast("Cancelado")
                    else -> try {
                        val o = JSONObject(raw)
                        val sel = o.optString("sel")
                        if (sel.isNotEmpty()) {
                            g.fields.add(Campo(name, sel))
                            Store.save()
                            toast("$name: ${o.optString("text").ifEmpty { "escolhido" }}")
                            testLog("escolhido $name sel=$sel texto=${o.optString("text")}")
                            Store.accounts.filter { it.gameId == g.id }.forEach { x -> tiles[x.id]?.wLast = 0L }
                        }
                    } catch (_: Exception) { }
                }
            }
        }
    }
    handler.postDelayed(poll, 600)
}

// ============================================================ cofre de logins

fun MainActivity.vaultMenu(a: Account) {
    if (!Cofre.has(a.id)) return setVault(a)
    val t = tiles[a.id]
    val items = mutableListOf<Pair<String, () -> Unit>>()
    if (t?.running == true) items += "Preencher agora" to { fillLogin(t, submit = true, auto = false) }
    items += (if (a.autoLogin) "Entrar sozinho se cair o login: ligado" else "Entrar sozinho se cair o login: desligado") to {
        a.autoLogin = !a.autoLogin; Store.save(); toast(if (a.autoLogin) "Vai entrar sozinho quando o jogo deslogar" else "Entrar sozinho: desligado")
    }
    items += "Trocar usuário e senha" to { setVault(a) }
    items += "Apagar login salvo" to {
        confirm("Apagar o login salvo?", "O usuário e a senha guardados desta conta vão ser apagados do cofre.") {
            Cofre.delete(a.id); a.autoLogin = false; Store.save(); toast("Login apagado do cofre")
        }
    }
    dialog().setTitle("Login salvo · ${a.name}").setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
}

fun MainActivity.setVault(a: Account) {
    val (uBox, uEt) = field("Usuário ou e-mail", "")
    val (pBox, pEt) = field("Senha", "", secret = true)
    dialog().setTitle("Login de ${a.name}")
        .setMessage("Fica guardado só neste celular, criptografado com uma chave do Android. O IdleBox só preenche no site do próprio jogo.")
        .setView(form(uBox, pBox))
        .setNegativeButton("Cancelar", null)
        .setPositiveButton("Salvar") { _, _ ->
            val u = uEt.text.toString().trim(); val p = pEt.text.toString()
            if (u.isEmpty() || p.isEmpty()) return@setPositiveButton toast("Preencha usuário e senha")
            try { Cofre.set(a.id, u, p); toast("Login salvo no cofre") } catch (e: Exception) { toast("Não salvou: ${e.message}") }
        }.show()
}

fun MainActivity.fillLogin(t: Tile, submit: Boolean, auto: Boolean) {
    val a = t.acc
    val (u, p) = Cofre.get(a.id) ?: return run { if (!auto) toast("Não consegui abrir o cofre") }
    val host = hostOf(Store.game(a.gameId)?.url ?: "")
    t.evalText(fillJs(u, p, host, submit)) { r ->
        testLog("cofre $r")
        when (r) {
            "ok" -> { Store.log(a, if (auto) "login preenchido sozinho" else "login preenchido", "auto"); if (!auto) toast("Login preenchido") }
            "nopw" -> if (!auto) toast("Não achei o campo de senha nessa tela")
            "host" -> if (!auto) toast("A conta está fora do site do jogo ($host), não preenchi")
            else -> if (!auto) toast("Não consegui preencher")
        }
    }
}

// ============================================================ janela flutuante e ordem das contas

fun MainActivity.enterFloating(a: Account) {
    if (Build.VERSION.SDK_INT < 26) return toast("Precisa do Android 8 ou mais novo")
    summaryOpen = false
    select(a.id)
    try {
        enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 10)).build())
    } catch (e: Exception) {
        toast("O celular não deixou abrir a janela flutuante")
    }
}

fun MainActivity.moveAccount(a: Account, dir: Int) {
    val i = Store.accounts.indexOf(a)
    val j = i + dir
    if (i < 0 || j !in Store.accounts.indices) return
    Store.accounts.removeAt(i)
    Store.accounts.add(j, a)
    Store.save()
    reorderTiles()
}

/** A grade segue a ordem da barra de contas. */
fun MainActivity.reorderTiles() {
    val ts = Store.accounts.mapNotNull { tiles[it.id]?.takeIf { t -> t.parent == tileLayout } }
    ts.forEach { tileLayout.removeView(it) }
    ts.forEach { tileLayout.addView(it) }
    renderAll()
}

// ============================================================ visual e idioma

fun MainActivity.openThemes() {
    val before = st.theme
    var pick = before
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(6), dp(16), dp(8)) }
    val rows = mutableListOf<Pair<String, View>>()
    fun mark() = rows.forEach { (id, v) -> v.background = bg(if (id == pick) alpha(Temas.de(id).accent, 0x30) else Color.TRANSPARENT, 12f, this, if (id == pick) Temas.de(id).accent else Color.TRANSPARENT, 2f) }
    Temas.lista.forEach { tm ->
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        row.addView(miniTema(tm), lp(dp(76), dp(48)))
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(TextView(context).apply { text = tm.nome + if (tm.id == "neon") "  ·  " + I18n.tr("padrão") else ""; textSize = 14.5f; setTypeface(tm.font, android.graphics.Typeface.BOLD); setTextColor(C.TEXT) })
            addView(text(tm.desc, 12f, C.MUTED).apply { setPadding(0, dp(3), 0, 0) })
        }, lp(0, WRAP, 1f))
        row.setOnClickListener { pick = tm.id; mark(); applyTheme(tm.id) }
        rows += tm.id to row
        list.addView(row, lp(MATCH, WRAP).apply { bottomMargin = dp(4) })
    }
    mark()
    var saved = false
    dialog().setTitle("Visual do IdleBox")
        .setView(ScrollView(this).apply { addView(list) })
        .setNegativeButton("Cancelar", null)
        .setPositiveButton("Usar este") { _, _ -> saved = true; toast("Visual: ${Temas.de(pick).nome}") }
        .setOnDismissListener { if (!saved && st.theme != before) applyTheme(before) }
        .show()
}

/** Miniatura do visual: barra das contas + 4 quadros com as cores do tema. */
fun Context.miniTema(tm: Tema): View {
    val r = dp(4 * tm.radius.coerceAtMost(1.5f)).toFloat()
    fun block(c: Int) = View(this).apply { background = android.graphics.drawable.GradientDrawable().apply { setColor(c); cornerRadius = r } }
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(4), dp(4), dp(4), dp(4))
        background = android.graphics.drawable.GradientDrawable().apply { setColor(tm.bg); cornerRadius = dp(7).toFloat(); setStroke(dp(1), tm.line2) }
    }
    val bar = block(tm.surface)
    val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    for (rr in 0..1) grid.addView(LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        for (cc in 0..1) addView(block(if (rr == 0 && cc == 0) tm.accent else tm.surface3), lp(0, MATCH, if (tm.bento && rr == 0 && cc == 0) 1.6f else 1f).apply { setMargins(dp(1), dp(1), dp(1), dp(1)) })
    }, lp(MATCH, 0, 1f))
    if (tm.dock) { root.addView(grid, lp(MATCH, 0, 1f)); root.addView(bar, lp(MATCH, dp(7)).apply { topMargin = dp(2) }) }
    else { root.addView(bar, lp(MATCH, dp(7)).apply { bottomMargin = dp(2) }); root.addView(grid, lp(MATCH, 0, 1f)) }
    return root
}

fun MainActivity.openLang() {
    val ids = listOf("auto", "pt", "en", "es")
    val names = ids.map { I18n.nomeDe(it) }.toTypedArray<CharSequence>()
    dialog().setTitle("Idioma")
        .setSingleChoiceItems(names, ids.indexOf(st.lang).coerceAtLeast(0)) { d, i ->
            st.lang = ids[i]
            Store.save()
            I18n.usar(st.lang)
            d.dismiss()
            applyTheme(st.theme) // remonta a tela no idioma novo
        }.show()
}

/** Escolhe o disfarce do navegador pro login do Google e reabre as contas com ele. */
fun MainActivity.openGoogleMode() {
    val ids = Chrome.MODES.map { it.first }
    val names = Chrome.MODES.map { "${it.second}\n${it.third}" }.toTypedArray<CharSequence>()
    dialog().setTitle("Login com Google")
        .setSingleChoiceItems(names, ids.indexOf(st.googleUA).coerceAtLeast(0)) { d, i ->
            if (st.googleUA != ids[i]) {
                st.googleUA = ids[i]
                Store.save()
                tiles.values.forEach { it.open() } // reabre as contas com o disfarce novo
                toast("Login com Google: ${Chrome.MODES[i].second}")
            }
            d.dismiss()
        }.show()
}

// ============================================================ agendador

object Agenda {
    val DIAS = listOf("Dom", "Seg", "Ter", "Qua", "Qui", "Sex", "Sáb")
    val ACOES = linkedMapOf("ligar" to "Ligar", "desligar" to "Desligar", "reiniciar" to "Reiniciar")

    /** A regra roda nesse minuto? [diaSemana]: 0 = domingo. */
    fun deveRodar(r: Regra, hora: String, diaSemana: Int): Boolean = r.on && r.hora == hora && diaSemana in r.dias

    fun texto(r: Regra): String {
        val dias = if (r.dias.size == 7) "todo dia" else r.dias.sorted().joinToString(", ") { DIAS[it] }
        val alvo = if (r.alvo == "todas") "todas as contas" else Store.acc(r.alvo)?.name ?: "conta apagada"
        return "${r.hora} · $dias · ${ACOES[r.acao] ?: r.acao} $alvo"
    }

    fun horaValida(h: String): String? {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").find(h.trim()) ?: return null
        val hh = m.groupValues[1].toInt(); val mm = m.groupValues[2].toInt()
        return if (hh in 0..23 && mm in 0..59) String.format("%02d:%02d", hh, mm) else null
    }
}

private var lastSchedKey = ""

fun MainActivity.runSchedule() {
    if (Store.schedule.isEmpty()) return
    val cal = Calendar.getInstance()
    val key = today() + " " + hhmm()
    if (key == lastSchedKey) return
    lastSchedKey = key
    val dow = cal.get(Calendar.DAY_OF_WEEK) - 1
    for (r in Store.schedule) {
        if (!Agenda.deveRodar(r, hhmm(), dow)) continue
        val alvos = if (r.alvo == "todas") Store.accounts.toList() else listOfNotNull(Store.acc(r.alvo))
        var delay = 0L
        alvos.forEach { a ->
            val t = tiles[a.id]
            when (r.acao) {
                "ligar" -> if (t?.running != true) { handler.postDelayed({ start(a.id); Store.log(a, "ligada pelo agendador", "auto") }, delay); delay += 1200 }
                "desligar" -> if (t?.running == true) { Store.log(a, "desligada pelo agendador", "auto"); stop(a.id) }
                "reiniciar" -> if (t?.running == true) optimize(t, "reiniciada pelo agendador")
            }
        }
        testLog("agendador ${r.acao} ${r.alvo}")
    }
}

fun MainActivity.openSchedule() {
    val rules = Store.schedule.map { Regra(it.id, it.hora, it.dias.toMutableSet(), it.acao, it.alvo, it.on) }.toMutableList()
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(4), dp(20), dp(8)) }
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun draw() {
        list.removeAllViews()
        if (rules.isEmpty()) list.addView(text("Nenhuma regra ainda.", 13f, C.MUTED).apply { setPadding(0, dp(6), 0, dp(6)) })
        rules.toList().forEach { r ->
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(4), dp(2), dp(4))
                background = bg(C.BG, 9f, context, C.LINE)
                addView(context.themedSwitch(r.on).apply { setOnCheckedChangeListener { _, c -> r.on = c } })
                addView(text(Agenda.texto(r), 13f, C.TEXT).apply { setPadding(dp(8), 0, dp(4), 0) }, lp(0, WRAP, 1f))
                addView(iconButton(R.drawable.ic_trash, "Apagar", C.MUTED) { rules.remove(r); draw() })
            }, lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
        }
    }
    draw()
    box.addView(text("Liga, desliga ou reinicia contas sozinho nos horários marcados (com o IdleBox aberto, mesmo em segundo plano).", 12.5f, C.TEXT2).apply { setPadding(0, 0, 0, dp(10)) })
    box.addView(list)
    box.addView(section("Nova regra"))
    val (horaBox, horaEt) = field("Hora (ex.: 08:00)", "08:00")
    box.addView(horaBox)
    // dias
    val dias = (0..6).toMutableSet()
    val diasRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, dp(4)) }
    val dayViews = Agenda.DIAS.mapIndexed { i, nome ->
        text(nome, 12f, C.TEXT, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
            setOnClickListener { if (!dias.remove(i)) dias.add(i); paint(this, i in dias) }
        }.also { diasRow.addView(it, lp(0, WRAP, 1f).apply { marginEnd = dp(3) }) }
    }
    dayViews.forEachIndexed { i, v -> paint(v, i in dias) }
    box.addView(diasRow)
    // ação e alvo
    var acao = "ligar"
    var alvo = "todas"
    val acaoBtn = pillButton("Fazer: Ligar", R.drawable.ic_power) { }
    val alvoBtn = pillButton("Em: todas as contas", R.drawable.ic_layers) { }
    acaoBtn.setOnClickListener {
        val keys = Agenda.ACOES.keys.toList()
        dialog().setTitle("Fazer").setItems(Agenda.ACOES.values.toTypedArray()) { _, i ->
            acao = keys[i]; ((acaoBtn.getChildAt(1)) as TextView).text = I18n.tr("Fazer: ${Agenda.ACOES[acao]}")
        }.show()
    }
    alvoBtn.setOnClickListener {
        val opts = listOf("todas" to "Todas as contas") + Store.accounts.map { it.id to "${it.name} (${Store.game(it.gameId)?.name ?: ""})" }
        dialog().setTitle("Em").setItems(opts.map { it.second }.toTypedArray()) { _, i ->
            alvo = opts[i].first; ((alvoBtn.getChildAt(1)) as TextView).text = I18n.tr("Em: ${opts[i].second}")
        }.show()
    }
    box.addView(acaoBtn, lp(MATCH, WRAP).apply { topMargin = dp(8) })
    box.addView(alvoBtn, lp(MATCH, WRAP).apply { topMargin = dp(8) })
    box.addView(pillButton("Adicionar regra", R.drawable.ic_plus, primary = true) {
        val h = Agenda.horaValida(horaEt.text.toString()) ?: return@pillButton toast("Hora inválida (use 08:00)")
        if (dias.isEmpty()) return@pillButton toast("Escolha pelo menos um dia")
        rules.add(Regra(uid("r"), h, dias.toMutableSet(), acao, alvo))
        rules.sortBy { it.hora }
        draw()
    }, lp(MATCH, WRAP).apply { topMargin = dp(10) })
    dialog().setTitle("Agendador")
        .setView(ScrollView(this).apply { addView(box) })
        .setNegativeButton("Cancelar", null)
        .setPositiveButton("Salvar") { _, _ ->
            Store.schedule.clear(); Store.schedule.addAll(rules); Store.save()
            toast("Agendador: ${rules.count { it.on }} regra(s) ativa(s)")
        }.show()
}

private fun Context.paint(v: TextView, on: Boolean) {
    v.background = bg(if (on) C.ACCENT_SOFT else Color.TRANSPARENT, 8f, this, if (on) C.ACCENT else C.LINE2)
    v.setTextColor(if (on) C.TEXT else C.MUTED)
}

// ============================================================ arranjos

fun MainActivity.openPresets() {
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(4), dp(20), dp(8)) }
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    var d: AlertDialog? = null
    fun draw() {
        list.removeAllViews()
        if (Store.presets.isEmpty()) list.addView(text("Nenhum arranjo salvo.", 13f, C.MUTED).apply { setPadding(0, dp(6), 0, dp(6)) })
        Store.presets.toList().forEach { p ->
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(4), dp(2), dp(4))
                background = bg(C.BG, 9f, context, C.LINE)
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(p.name, 14f, C.TEXT, true))
                    addView(text("${p.on.size} conta(s) · ${if (p.view == "grid") "grade" else "abas"}", 12f, C.MUTED).apply { setPadding(0, dp(3), 0, 0) })
                }, lp(0, WRAP, 1f))
                addView(pillButton("Usar", null) { d?.dismiss(); applyPreset(p) })
                addView(iconButton(R.drawable.ic_trash, "Apagar", C.MUTED) { Store.presets.remove(p); Store.save(); draw() })
            }, lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
        }
    }
    draw()
    box.addView(text("Um arranjo guarda quais contas ficam ligadas e o jeito da tela. Trocar de arranjo liga e desliga as contas sozinho.", 12.5f, C.TEXT2).apply { setPadding(0, 0, 0, dp(10)) })
    box.addView(list)
    val on = Store.accounts.filter { tiles[it.id]?.running == true }
    box.addView(section("Salvar o que está ligado agora (${on.size})"))
    val (nameBox, nameEt) = field("Nome", "", "Farm noturno")
    box.addView(nameBox)
    box.addView(pillButton("Salvar arranjo", R.drawable.ic_plus) {
        if (on.isEmpty()) return@pillButton toast("Ligue pelo menos uma conta")
        Store.presets.add(Arranjo(uid("p"), nameEt.text.toString().trim().ifEmpty { "Arranjo ${Store.presets.size + 1}" }, on.map { it.id }, st.view))
        Store.save(); nameEt.setText(""); draw()
    }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
    d = dialog().setTitle("Arranjos").setView(ScrollView(this).apply { addView(box) }).setPositiveButton("Fechar", null).show()
}

fun MainActivity.applyPreset(p: Arranjo) {
    toast("Arranjo: ${p.name}")
    summaryOpen = false
    st.view = p.view
    tiles.values.filter { it.running && it.acc.id !in p.on }.map { it.acc.id }.forEach { stop(it) }
    var delay = 0L
    p.on.forEach { id ->
        if (Store.acc(id) != null && tiles[id]?.running != true) { handler.postDelayed({ start(id) }, delay); delay += 1200 }
    }
    handler.postDelayed({ reorderTiles() }, delay + 300)
    Store.save()
    renderAll()
}

// ============================================================ "meu jogo não funciona"

fun MainActivity.openReport(a: Account?) {
    val g = a?.let { Store.game(it.gameId) } ?: Store.games.firstOrNull()
    if (g == null) return toast("Adicione um jogo primeiro")
    val (whatBox, whatEt) = field("O que acontece?", "", "ex.: a tela fica preta depois do login; o jogo não salva…", multi = true)
    val (logRow, logSw) = switchRow("Mandar o histórico recente da conta", true, "Ajuda a achar o problema (quedas, erros, reaberturas)")
    dialog().setTitle("Meu jogo não funciona")
        .setMessage("Abre uma página no GitHub do IdleBox já preenchida. Você confere o texto e envia por lá (precisa de conta no GitHub). Nenhuma senha ou login vai junto.")
        .setView(form(whatBox, logRow))
        .setNegativeButton("Cancelar", null)
        .setPositiveButton("Abrir no GitHub") { _, _ ->
            val wv = android.webkit.WebView.getCurrentWebViewPackage()
            val hist = if (a != null && logSw.isChecked) a.history.take(12).joinToString("\n") { "- ${it.d} ${it.t} ${it.text}" } else ""
            val body = buildString {
                appendLine("**Jogo:** ${g.name}"); appendLine("**Endereço:** ${g.url}"); appendLine()
                appendLine("**O que acontece:**"); appendLine(whatEt.text.toString().trim().ifEmpty { "(não descrito)" }); appendLine()
                appendLine("**Sistema:**")
                appendLine("- IdleBox ${Updater.currentName(this@openReport)} (Android)")
                appendLine("- Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("- WebView ${wv?.versionName ?: "?"} · login separado: ${if (Profiles.supported) "sim" else "não"}")
                appendLine("- Versão de computador: ${if (g.desktop) "sim" else "não"} · bloquear anúncios: ${if (st.blockAds) "ligado" else "desligado"}")
                if (hist.isNotEmpty()) { appendLine(); appendLine("**Histórico recente:**"); append(hist) }
            }.take(5500)
            val uri = Uri.parse("https://github.com/KrulTepesk/idlebox/issues/new").buildUpon()
                .appendQueryParameter("title", "Jogo não funciona: ${g.name}")
                .appendQueryParameter("body", body)
                .appendQueryParameter("labels", "jogo não funciona").build()
            try { startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: Exception) { toast("Nenhum navegador encontrado") }
        }.show()
}

// ============================================================ exportar / importar

private var exportSecrets = false

fun MainActivity.exportCfg() {
    val (secRow, secSw) = switchRow("Incluir webhook do Discord e token do Telegram", false, "Deixe desligado se for mandar o arquivo pra alguém")
    dialog().setTitle("Exportar configurações")
        .setMessage("Salva jogos, contas, ajustes, agendador e arranjos num arquivo. Logins das contas e senhas do cofre nunca vão junto.")
        .setView(form(secRow))
        .setNegativeButton("Cancelar", null)
        .setPositiveButton("Escolher onde salvar") { _, _ ->
            exportSecrets = secSw.isChecked
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "IdleBox-config-${today()}.json")
            try { startActivityForResult(i, REQ_EXPORT) } catch (_: Exception) { toast("Não encontrei onde salvar arquivos") }
        }.show()
}

fun MainActivity.importCfg() {
    val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
    try { startActivityForResult(i, REQ_IMPORT) } catch (_: Exception) { toast("Não encontrei o seletor de arquivos") }
}

fun MainActivity.onDocResult(requestCode: Int, resultCode: Int, data: Intent?) {
    val uri = data?.data
    if (resultCode != Activity.RESULT_OK || uri == null) return
    if (requestCode == REQ_EXPORT) {
        try {
            val cfg = Store.toJson(withSecrets = exportSecrets)
            cfg.optJSONArray("accounts")?.let { arr -> for (k in 0 until arr.length()) arr.getJSONObject(k).remove("lastUrl") }
            val o = JSONObject().put("tipo", "idlebox-config").put("plataforma", "android")
                .put("versao", Updater.currentName(this)).put("exportado", System.currentTimeMillis()).put("cfg", cfg)
            contentResolver.openOutputStream(uri)?.use { it.write(o.toString(2).toByteArray(Charsets.UTF_8)) }
            toast("Configurações exportadas")
        } catch (e: Exception) { toast("Não salvou: ${e.message}") }
        return
    }
    if (requestCode != REQ_IMPORT) return
    val o = try {
        JSONObject(contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) })
    } catch (_: Exception) { return toast("Esse arquivo não é uma configuração do IdleBox.") }
    val c = if (o.optString("tipo") == "idlebox-config") o.optJSONObject("cfg") else o
    if (c == null || c.optJSONArray("games") == null || c.optJSONArray("accounts") == null) return toast("Esse arquivo não é uma configuração do IdleBox.")
    val doAndroid = o.optString("plataforma") == "android"
    confirm("Importar configurações?",
        "O arquivo tem ${c.optJSONArray("games")!!.length()} jogo(s) e ${c.optJSONArray("accounts")!!.length()} conta(s)" +
            (if (doAndroid) "" else " (da versão de PC: só jogos, contas, agendador e arranjos)") +
            ". Tudo o que está aqui agora vai ser trocado e as contas ligadas vão ser desligadas.") {
        tiles.keys.toList().forEach { stop(it) }
        val kd = st.discord; val kt = st.tgToken; val kc = st.tgChat; val ks = st.lastSeenVersion; val kn = st.notifiedVersion
        Store.fromJson(c, withSettings = doAndroid)
        if (doAndroid) {
            // não perde os segredos nem o controle de versão que já estavam aqui
            if (st.discord.isEmpty()) st.discord = kd
            if (st.tgToken.isEmpty()) st.tgToken = kt
            if (st.tgChat.isEmpty()) st.tgChat = kc
            st.lastSeenVersion = ks; st.notifiedVersion = kn
        }
        Store.accounts.forEach { it.autostart = false }
        st.selected = Store.accounts.firstOrNull()?.id
        Store.writeNow()
        applyTheme(st.theme)
        toast("Configurações importadas")
    }
}
