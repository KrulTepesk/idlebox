package com.krul.idlebox

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.ImageView
import android.widget.Toast
import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.util.Rational

class MainActivity : Activity() {
    internal val handler = Handler(Looper.getMainLooper())
    internal val tiles = LinkedHashMap<String, Tile>()
    internal lateinit var tileLayout: TileLayout
    private lateinit var chips: LinearLayout
    private lateinit var chipScroll: HorizontalScrollView
    private lateinit var subtitle: TextView
    private lateinit var emptyView: LinearLayout
    private lateinit var summaryScroll: ScrollView
    private lateinit var summaryBox: LinearLayout
    private lateinit var viewBtn: FrameLayout
    private lateinit var updateBar: LinearLayout
    private lateinit var updateBarTitle: TextView
    private lateinit var updateBarSub: TextView
    private lateinit var topBar: LinearLayout
    internal var inPip = false
    /** conta em tela cheia (null = normal) */
    internal var fullId: String? = null
    /** saindo de verdade (fecha as contas); senão, ao fechar a tela o jogo continua rodando */
    internal var quitting = false
    private lateinit var rootBox: LinearLayout
    private lateinit var contentBox: FrameLayout
    private var updating = false
    private var updateInfo: Updater.Info? = null
    private var lastUpdateCheck = 0L
    internal var summaryOpen = false
    private var lastTick = System.currentTimeMillis()
    private var lastMemCheck = 0L
    private var lastLowMemOpt = 0L
    private var appMemMb = 0.0
    private var lastServiceCount = -1

    val selectedId: String? get() = Store.settings.selected
    internal val st get() = Store.settings

    // ======================================================== ciclo de vida

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isDebuggable()) Demo.seedIfAsked(this, intent)
        Store.load(this)
        if (isDebuggable()) Demo.applyExtras(intent)
        Temas.usar(st.theme)
        I18n.usar(st.lang)
        Cofre.load(this)
        KeepAliveService.channels(this)
        edgeToEdge()
        setContentView(buildUi())
        applyWindowColors() // depois do setContentView: antes disso a janela ainda não existe
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        if (!Profiles.supported && Store.accounts.size > 1) {
            toast("Atualize o \"Android System WebView\" na Play Store pra cada conta ter login separado.")
        }
        // contas que continuaram rodando com a tela do app fechada: voltam na hora, sem recarregar
        val kept = Store.accounts.filter { WebPool.kept.containsKey(it.id) }
        kept.forEach { start(it.id, persist = false) }
        WebPool.clear() // sobrou alguma (conta apagada)? fecha
        // religa as contas que estavam ligadas, uma de cada vez
        Store.accounts.filter { it.autostart && it !in kept }.forEachIndexed { i, a -> handler.postDelayed({ start(a.id, persist = false) }, i * 1200L) }
        if (st.selected == null) st.selected = Store.accounts.firstOrNull()?.id
        renderAll()
        lastUpdateCheck = System.currentTimeMillis() - 3_600_000L + 15_000L // primeira checagem 15 s depois de abrir
        if (!(isDebuggable() && intent.hasExtra("abrir"))) handler.postDelayed({ maybeShowChangelog() }, 1500)
        handler.postDelayed(tick, 2000)
        if (isDebuggable()) Demo.preview(this, intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isDebuggable()) {
            val change = intent.hasExtra("tema") || intent.hasExtra("view") || intent.hasExtra("lang")
            Demo.applyExtras(intent)
            if (change) { I18n.usar(st.lang); summaryOpen = false; applyTheme(st.theme) }
            Demo.preview(this, intent)
        }
    }

    internal fun isDebuggable() = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    @Suppress("DEPRECATION")
    private fun applyWindowColors() {
        window.statusBarColor = C.SURFACE
        window.navigationBarColor = if (Temas.atual.dock) C.SURFACE else C.BG
        if (Build.VERSION.SDK_INT >= 30) {
            val light = Temas.atual.light
            window.decorView // garante que a janela foi criada
            window.insetsController?.setSystemBarsAppearance(
                if (light) (android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS) else 0,
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            )
        }
    }

    /** Troca o visual na hora, sem fechar as contas. */
    fun applyTheme(id: String) {
        st.theme = id
        Temas.usar(id)
        Store.save()
        val ts = tiles.values.toList()
        ts.forEach { (it.parent as? ViewGroup)?.removeView(it) }
        setContentView(buildUi())
        applyWindowColors()
        // mantém a ordem da barra de contas
        Store.accounts.mapNotNull { tiles[it.id] }.forEach { t -> tileLayout.addView(t); t.restyle() }
        renderAll()
        // o WebView às vezes não se redesenha depois de trocar de lugar
        handler.postDelayed({ tiles.values.forEach { it.applyNarrow(it.width); it.webView?.invalidate(); it.webView?.requestLayout() } }, 250)
        handler.postDelayed({ tiles.values.forEach { it.applyNarrow(it.width) } }, 1200)
        renderUpdateBar()
        if (fullId != null || inPip) applyChrome()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        Store.writeNow()
        if (!quitting && tiles.values.any { it.running }) {
            // o Android fechou a tela (ou ela foi tirada dos recentes) mas o app segue vivo pelo
            // serviço: os jogos continuam rodando e voltam iguais quando o app abrir de novo
            tiles.values.forEach { it.detachToPool() }
            if (isDebuggable()) android.util.Log.i("IdleBoxTest", "tela fechada, ${WebPool.kept.size} conta(s) guardada(s) rodando")
        } else {
            tiles.values.forEach { it.destroyWebView() }
            WebPool.clear()
            KeepAliveService.update(this, 0, false)
        }
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        Store.writeNow()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        onDocResult(requestCode, resultCode, data)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        applyChrome()
    }

    // ======================================================== tela cheia

    /** Mostra ou esconde as barras do app (janela flutuante e tela cheia mostram só o jogo). */
    private fun applyChrome() {
        val bare = inPip || fullId != null
        for (i in 0 until rootBox.childCount) {
            val v = rootBox.getChildAt(i)
            if (v !== contentBox) v.visibility = if (bare) View.GONE else View.VISIBLE
        }
        if (!bare) renderUpdateBar()
        tileLayout.only = bare
        tiles.values.forEach { it.setFull(fullId == it.acc.id && !inPip) }
        renderAll()
    }

    /** Jogo na tela toda: some a barra do app, as barras do Android e a tela não apaga sozinha. */
    fun enterFull(id: String) {
        if (tiles[id]?.running != true) return
        if (summaryOpen) summaryOpen = false
        st.selected = id
        fullId = id
        applyChrome()
        immersive(true)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        toast("Tela cheia: toque no X no canto ou use o voltar pra sair")
    }

    fun exitFull() {
        if (fullId == null) return
        fullId = null
        applyChrome()
        immersive(false)
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    @Suppress("DEPRECATION")
    private fun immersive(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            val c = window.insetsController ?: return
            if (on) {
                c.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                c.hide(WindowInsets.Type.systemBars())
            } else {
                c.show(WindowInsets.Type.systemBars())
            }
        } else {
            window.decorView.systemUiVisibility = if (on) {
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            } else {
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && fullId != null) immersive(true) // volta a esconder as barras depois de um aviso/diálogo
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val sel = selectedId?.let { tiles[it] }
        when {
            fullId != null -> exitFull()
            summaryOpen -> { summaryOpen = false; renderAll() }
            sel != null && !tileLayout.grid && sel.canGoBack() -> sel.goBack()
            // não fecha o app: só manda pro segundo plano e as contas continuam rodando
            else -> moveTaskToBack(true)
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            optimizeOldestHidden("o Android avisou que a memória está acabando")
        }
    }

    @Suppress("DEPRECATION")
    private fun edgeToEdge() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    // ======================================================== interface

    @Suppress("DEPRECATION")
    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.BG)
        }
        root.setOnApplyWindowInsetsListener { v, ins ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else {
                v.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
            }
            ins
        }

        // ---- barra do topo
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(6), 0)
            setBackgroundColor(C.SURFACE)
        }
        topBar = top
        top.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            contentDescription = "IdleBox"
        }, lp(dp(36), dp(36)))
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
            addView(text("IdleBox", 16f, C.TEXT, true))
            subtitle = text("", 11.5f, C.MUTED).apply { setPadding(0, dp(3), 0, 0) }
            addView(subtitle)
        }
        top.addView(titles, lp(0, WRAP, 1f))
        viewBtn = iconButton(R.drawable.ic_grid, "Abas ou grade", iconDp = 20, sizeDp = 42) {
            st.view = if (st.view == "grid") "tabs" else "grid"; summaryOpen = false; Store.save(); renderAll()
        }
        top.addView(viewBtn)
        top.addView(iconButton(R.drawable.ic_chart, "Resumo do dia", iconDp = 20, sizeDp = 42) { summaryOpen = !summaryOpen; renderAll() })
        top.addView(iconButton(R.drawable.ic_settings, "Configurações", iconDp = 20, sizeDp = 42) { openSettings() })
        root.addView(top, lp(MATCH, dp(58)))

        // ---- faixa de atualização (aparece quando sai versão nova; um toque atualiza)
        updateBarTitle = text("", 13.5f, if (Temas.atual.light) Color.parseColor("#14532D") else Color.parseColor("#DCFCE7"), true)
        updateBarSub = text("toque aqui pra atualizar agora", 12f, if (Temas.atual.light) Color.parseColor("#166534") else Color.parseColor("#86EFAC")).apply { setPadding(0, dp(3), 0, 0) }
        updateBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(10), dp(10))
            background = ripple(bg(Color.parseColor("#2922C55E"), 12f, context, Color.parseColor("#8022C55E")))
            visibility = View.GONE
            addView(icon(R.drawable.ic_download, Color.parseColor("#4ADE80"), 20))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
                addView(updateBarTitle)
                addView(updateBarSub)
            }, lp(0, WRAP, 1f))
            addView(text("Atualizar", 12.5f, Color.parseColor("#052E16"), true).apply {
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = bg(C.OK, 8f, context)
            })
            setOnClickListener { startUpdate() }
        }
        root.addView(updateBar, lp(MATCH, WRAP).apply { setMargins(dp(10), dp(8), dp(10), dp(4)) })

        // ---- abas das contas
        chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
        }
        chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(C.SURFACE)
            addView(chips, ViewGroup.LayoutParams(WRAP, MATCH))
        }
        if (!Temas.atual.dock) {
            root.addView(chipScroll, lp(MATCH, dp(50)))
            root.addView(View(this).apply { setBackgroundColor(C.LINE) }, lp(MATCH, 1))
        }

        // ---- conteúdo
        val content = FrameLayout(this)
        contentBox = content
        rootBox = root
        tileLayout = TileLayout(this)
        content.addView(tileLayout, FrameLayout.LayoutParams(MATCH, MATCH))
        emptyView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), 0, dp(32), 0)
        }
        content.addView(emptyView, FrameLayout.LayoutParams(MATCH, MATCH))
        summaryBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(24))
        }
        summaryScroll = ScrollView(this).apply {
            setBackgroundColor(C.BG)
            addView(summaryBox, ViewGroup.LayoutParams(MATCH, WRAP))
        }
        content.addView(summaryScroll, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(content, lp(MATCH, 0, 1f))
        if (Temas.atual.dock) {
            // Dock: as contas ficam numa barra embaixo
            root.addView(View(this).apply { setBackgroundColor(C.LINE) }, lp(MATCH, 1))
            chipScroll.setBackgroundColor(C.SURFACE)
            root.addView(chipScroll, lp(MATCH, dp(62)))
        }
        return root
    }

    fun renderAll() {
        tileLayout.grid = st.view == "grid"
        tileLayout.selectedId = selectedId
        tileLayout.refresh()
        viewBtn.setIcon(if (st.view == "grid") R.drawable.ic_layers else R.drawable.ic_grid, if (st.view == "grid") C.ACCENT else C.TEXT2)
        refreshChips()
        renderEmpty()
        summaryScroll.visibility = if (summaryOpen) View.VISIBLE else View.GONE
        if (summaryOpen) renderSummary()
        updateSubtitle()
    }

    fun refreshChips() {
        chips.removeAllViews()
        var selChip: View? = null
        for (a in Store.accounts) {
            val t = tiles[a.id]
            val sel = a.id == selectedId
            val av = Temas.atual.avatars
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(if (av) 5 else 12), 0, dp(14), 0)
                background = ripple(bg(if (sel) C.ACCENT_SOFT else C.SURFACE2, 18f, context, if (sel) C.ACCENT_LINE else C.LINE, if (Temas.atual.id == "pixel") 2f else 1f))
            }
            val color = when {
                t == null || !t.running -> C.MUTED
                t.state != null || t.wDownSince > 0 || t.wOffline -> C.WARN
                else -> C.OK
            }
            if (av) {
                chip.addView(FrameLayout(this).apply {
                    addView(avatar(iniciais(a.name), 28, if (t?.running == true) corDe(a.id) else C.SURFACE3, if (t?.running == true) Color.parseColor("#0B0D18") else C.TEXT2),
                        FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
                    addView(dot(color, 9).apply { layoutParams = FrameLayout.LayoutParams(dp(9), dp(9), Gravity.END or Gravity.TOP) })
                }, lp(dp(32), dp(32)))
            } else chip.addView(dot(color))
            chip.addView(text(a.name, 13f, if (sel) C.TEXT else C.TEXT2, sel).apply {
                layoutParams = lp(WRAP, WRAP).apply { marginStart = dp(8) }
            })
            chip.setOnClickListener {
                summaryOpen = false
                if (tiles[a.id]?.running != true) start(a.id)
                select(a.id)
            }
            chip.setOnLongClickListener { accountMenu(a); true }
            if (sel) selChip = chip
            chips.addView(chip, lp(WRAP, dp(if (av) 40 else 36)).apply { marginEnd = dp(8) })
        }
        chips.addView(iconButton(R.drawable.ic_plus, "Adicionar", C.TEXT, sizeDp = 36) { addMenu() }.apply {
            background = ripple(bg(Color.TRANSPARENT, 18f, context, C.LINE2))
        })
        // rola a faixa de abas até a conta selecionada (se estiver fora da tela)
        selChip?.let { c ->
            chipScroll.post {
                val left = c.left - dp(10)
                val right = c.right + dp(10) - chipScroll.width
                when {
                    left < chipScroll.scrollX -> chipScroll.smoothScrollTo(left, 0)
                    right > chipScroll.scrollX -> chipScroll.smoothScrollTo(right, 0)
                }
            }
        }
    }

    private fun renderEmpty() {
        emptyView.removeAllViews()
        val anyRunning = tiles.values.any { it.running }
        emptyView.visibility = if (anyRunning || summaryOpen) View.GONE else View.VISIBLE
        if (anyRunning) return
        emptyView.addView(FrameLayout(this).apply {
            background = bg(C.ACCENT_SOFT, 18f, context)
            addView(icon(R.drawable.ic_gamepad, C.ACCENT, 30), FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        }, lp(dp(64), dp(64)))
        val noGames = Store.games.isEmpty()
        emptyView.addView(text(if (noGames) "Bem-vindo ao IdleBox" else "Nenhuma conta ligada", 18f, C.TEXT, true).apply { setPadding(0, dp(16), 0, dp(6)) })
        emptyView.addView(text(
            if (noGames) "Adicione um jogo idle pra começar. Cada conta fica com o login separado e continua rodando com a tela desligada."
            else "Toque numa conta lá em cima pra ligar. Segure o dedo nela pra ver as opções.",
            13f, C.MUTED,
        ).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(18)) })
        if (noGames) emptyView.addView(pillButton("Adicionar jogo", R.drawable.ic_plus, primary = true) { addGame() })
    }

    fun updateSubtitle() {
        val on = tiles.values.count { it.running }
        val am = getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val free = mi.availMem / 1048576.0
        subtitle.text = I18n.tr("$on de ${Store.accounts.size} ligadas · app ${if (appMemMb > 0) fmtMB(appMemMb) else "—"} · livre ${fmtMB(free)}")
    }

    // ======================================================== contas

    fun select(id: String) {
        st.selected = id
        Store.save()
        renderAll()
    }

    fun start(id: String, persist: Boolean = true) {
        val a = Store.acc(id) ?: return
        val t = tiles.getOrPut(id) { Tile(this, a) }
        if (t.running) return
        t.running = true
        t.startedAt = System.currentTimeMillis()
        t.lastOpt = t.startedAt
        t.wLast = t.startedAt
        t.state = "abrindo"
        t.wFails = 0; t.wDownSince = 0; t.wAttempts = 0; t.wAlerted = false; t.wOffline = false
        if (t.parent == null) tileLayout.addView(t)
        if (persist) { a.autostart = true; Store.save() }
        if (st.selected == null || tiles[st.selected!!]?.running != true) st.selected = id
        t.open()
        renderAll()
        updateService()
    }

    fun stop(id: String) {
        if (fullId == id) exitFull()
        val t = tiles.remove(id) ?: return
        t.destroyWebView()
        t.running = false
        tileLayout.removeView(t)
        Store.acc(id)?.let { it.autostart = false }
        Store.save()
        if (st.selected == id) st.selected = tiles.keys.firstOrNull() ?: id
        renderAll()
        updateService()
    }

    fun optimize(t: Tile, reason: String = "") {
        if (!t.running || t.state != null) return
        t.state = "otimizando"
        t.refreshHeader()
        t.lastOpt = System.currentTimeMillis()
        t.acc.day().dayOpt++
        t.destroyWebView()
        handler.postDelayed({
            if (!t.running) return@postDelayed
            t.state = "abrindo"
            t.open()
            Store.log(t.acc, (reason.ifEmpty { "otimizada" }) + ": reabriu do zero e liberou a memória da página", if (reason.isEmpty()) "" else "auto")
            if (reason.isEmpty()) toast("${t.acc.name} otimizada")
        }, 500)
    }

    fun onRendererGone(t: Tile, crashed: Boolean) {
        Store.log(t.acc, if (crashed) "o navegador da conta travou: reabrindo" else "o Android fechou a conta por falta de memória: reabrindo", "err")
        t.state = "abrindo"
        t.refreshHeader()
        handler.postDelayed({ if (t.running) t.open() }, 1500)
    }

    fun toggleMute(t: Tile) {
        t.muted = !t.muted
        t.applyMute()
    }

    /** Reabre a conta escondida que está há mais tempo sem reiniciar (pouca memória livre). */
    private fun optimizeOldestHidden(reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastLowMemOpt < 120_000) return
        val ok = tiles.values.filter { it.running && it.state == null && it.wDownSince == 0L }
        val cand = (ok.filter { !it.shown }.ifEmpty { ok.filter { it.acc.id != selectedId } }.ifEmpty { ok })
            .minByOrNull { it.lastOpt } ?: return
        lastLowMemOpt = now
        optimize(cand, "otimizada sozinha ($reason)")
    }

    internal fun updateService() {
        val n = tiles.values.count { it.running }
        if (n == lastServiceCount) return
        lastServiceCount = n
        KeepAliveService.update(this, n, st.keepAwake)
    }

    // ======================================================== vigia + medição (a cada 2 s)

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val dt = minOf(now - lastTick, 15_000L)
            lastTick = now
            var any = false
            for (t in tiles.values) {
                if (!t.running) continue
                any = true
                t.acc.day().dayMs += dt
                if (t.state != null) continue
                if ((st.watch || needsProbe(t.acc)) && now - t.wLast > st.watchSec * 1000L) watch(t)
                if (t.wDownSince == 0L && t.acc.restartHours > 0 && now - t.lastOpt > t.acc.restartHours * 3_600_000L) {
                    optimize(t, "reinício programado (${t.acc.restartHours} h)")
                }
                t.refreshHeader()
            }
            if (any && now - lastMemCheck > 10_000) {
                lastMemCheck = now
                Thread {
                    val mi = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
                    val mb = mi.totalPss / 1024.0
                    handler.post { appMemMb = mb }
                }.start()
                val am = getSystemService(ActivityManager::class.java)
                val sys = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
                if (st.lowMemMb > 0 && (sys.availMem / 1048576 < st.lowMemMb || sys.lowMemory)) {
                    optimizeOldestHidden("memória livre abaixo de ${st.lowMemMb} MB")
                }
                Store.save()
            }
            try { runSchedule() } catch (_: Exception) { }
            if (now - lastUpdateCheck > 3_600_000L) { lastUpdateCheck = now; checkUpdate(false) }
            updateSubtitle()
            if (summaryOpen) renderSummary()
            handler.postDelayed(this, if (hasWindowFocus()) 2000 else 5000)
        }
    }

    private fun dropWords(a: Account): List<String> =
        (st.dropWords + "," + (Store.game(a.gameId)?.dropWords ?: "")).split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    private fun watch(t: Tile) {
        if (t.wBusy) return
        t.wBusy = true
        t.wLast = System.currentTimeMillis()
        t.probe(dropWords(t.acc), triggersOf(t.acc), Store.game(t.acc.gameId)?.fields ?: emptyList()) { res ->
            t.wBusy = false
            if (!t.running || t.state != null) return@probe
            if (res.alive) handleProbeExtras(t, res)
            if (!st.watch) return@probe
            val a = t.acc
            val gname = Store.game(a.gameId)?.name ?: ""
            if (res.alive && !res.online) {
                if (!t.wOffline) { t.wOffline = true; Store.log(a, "sem internet: esperando a conexão voltar", "err"); refreshChips() }
                return@probe
            }
            if (t.wOffline) { t.wOffline = false; refreshChips() }
            if (res.alive && res.hit == null) {
                if (t.wDownSince > 0) {
                    val secs = System.currentTimeMillis() - t.wDownSince
                    Store.log(a, "voltou sozinha em ${fmtDur(secs)}")
                    toast("${a.name} voltou (${fmtDur(secs)})")
                    if (t.wAlerted || st.alertEachDrop) Alerts.send(this, "✅ ${a.name} voltou", "$gname · ficou fora ${fmtDur(secs)}")
                }
                t.wFails = 0; t.wDownSince = 0; t.wAttempts = 0; t.wAlerted = false
                refreshChips()
                return@probe
            }
            t.wFails++
            // confirma na próxima checagem (em metade do tempo) antes de agir
            if (t.wFails < 2 && t.wDownSince == 0L) { t.wLast -= st.watchSec * 500L; return@probe }
            val why = if (res.alive) "caiu (\"${res.hit}\")" else "travou (a página parou de responder)"
            val short = why.substringBefore(" (")
            if (t.wDownSince == 0L) {
                t.wDownSince = System.currentTimeMillis()
                a.day().dayDrops++
                Store.log(a, why, "err")
                toast("${a.name} $short · recuperando…")
                if (st.alertEachDrop) Alerts.send(this, "⚠️ ${a.name} $short", "$gname · tentando recuperar sozinho")
            }
            t.wAttempts++
            if (t.wAttempts >= 4 && !t.wAlerted) {
                t.wAlerted = true
                Store.log(a, "não voltou depois de 3 tentativas: precisa de você", "err")
                Alerts.send(this, "🛑 ${a.name} precisa de você", "$gname · $why. Tentei recuperar 3 vezes e não voltou.", shot = if (st.alertShot) capturar(t.webView) else null)
            }
            refreshChips()
            if (t.wAttempts % 2 == 1 && res.alive) t.reload() else optimize(t, "reaberta pelo vigia")
            // espera mais a cada tentativa: 30 s, 60 s, 90 s... até 3 min
            t.wLast = System.currentTimeMillis() + minOf(t.wAttempts * 30, 180) * 1000L - st.watchSec * 1000L
        }
    }

    // ======================================================== resumo do dia

    private fun renderSummary() {
        summaryBox.removeAllViews()
        val accs = Store.accounts
        var ms = 0L; var opt = 0; var drops = 0
        accs.forEach { val d = it.day(); ms += d.dayMs; opt += d.dayOpt; drops += d.dayDrops }
        val on = tiles.values.count { it.running }
        val downNow = tiles.values.count { it.running && (it.wDownSince > 0 || it.wOffline) }
        summaryBox.addView(text("Resumo do dia", 18f, C.TEXT, true).apply { setPadding(dp(2), dp(4), 0, dp(12)) })

        fun kpi(res: Int, label: String, value: String, sub: String = "", bad: Boolean = false) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = bg(C.SURFACE, 12f, context, C.LINE)
            addView(FrameLayout(context).apply {
                background = bg(if (bad) alpha(C.BAD, 0x24) else C.ACCENT_SOFT, 10f, context)
                addView(icon(res, if (bad) C.BAD_TEXT else C.ACCENT, 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            }, lp(dp(36), dp(36)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
                addView(text(label, 11.5f, C.MUTED))
                addView(text(value, 18f, C.TEXT, true).apply { setPadding(0, dp(3), 0, 0) })
                if (sub.isNotEmpty()) addView(text(sub, 11f, C.MUTED).apply { setPadding(0, dp(2), 0, 0) })
            }, lp(0, WRAP, 1f))
        }
        fun row(a: View, b: View) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(a, lp(0, WRAP, 1f).apply { marginEnd = dp(5) })
            addView(b, lp(0, WRAP, 1f).apply { marginStart = dp(5) })
        }
        summaryBox.addView(row(
            kpi(R.drawable.ic_layers, "Contas ligadas", "$on/${accs.size}"),
            kpi(R.drawable.ic_clock, "Farmando hoje", fmtDur(ms), "todas somadas"),
        ), lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
        summaryBox.addView(row(
            kpi(R.drawable.ic_gauge, "Otimizações hoje", "$opt"),
            kpi(R.drawable.ic_shield, "Quedas hoje", "$drops",
                if (downNow > 0) "$downNow recuperando agora" else if (drops > 0) "todas recuperadas" else "nenhuma", downNow > 0),
        ), lp(MATCH, WRAP).apply { bottomMargin = dp(16) })

        if (accs.isEmpty()) { summaryBox.addView(text("Nenhuma conta ainda.", 13f, C.MUTED)); return }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = bg(C.SURFACE, 12f, context, C.LINE) }
        accs.forEachIndexed { i, a ->
            val t = tiles[a.id]
            val d = a.day()
            val (stTxt, stColor) = when {
                t == null || !t.running -> "desligada" to C.MUTED
                t.state != null -> (t.state ?: "") to C.WARN
                t.wDownSince > 0 || t.wOffline -> "recuperando" to C.BAD
                else -> "rodando" to C.OK
            }
            val last = a.history.firstOrNull { it.d == today() }
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(8), dp(10))
                background = ripple(bg(Color.TRANSPARENT, 0f, context))
                addView(avatar(iniciais(a.name), 30, if (t?.running == true) corDe(a.id) else C.SURFACE3, if (t?.running == true) Color.parseColor("#0B0D18") else C.TEXT2))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), 0, dp(6), 0)
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(text(a.name, 14f, C.TEXT, true))
                        addView(dot(stColor, 7).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = dp(8) })
                        addView(text(stTxt, 12f, if (stColor == C.BAD) C.BAD_TEXT else C.TEXT2).apply { setPadding(dp(5), 0, 0, 0) })
                    })
                    addView(text("hoje ${fmtDur(d.dayMs)} · ${d.dayOpt} otimiz. · ${d.dayDrops} quedas", 12f, C.TEXT2).apply { setPadding(0, dp(4), 0, 0) })
                    dataLine(a, t)?.let { addView(text(it, 12f, C.OK).apply { setPadding(0, dp(4), 0, 0) }) }
                    if (last != null) addView(text("${last.t}  ${last.text}", 11.5f, C.MUTED).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, dp(3), 0, 0) })
                }, lp(0, WRAP, 1f))
                addView(pillButton(if (t?.running == true) "Ver" else "Ligar", if (t?.running == true) R.drawable.ic_layers else R.drawable.ic_play) {
                    summaryOpen = false
                    if (t?.running == true) { st.view = "tabs"; select(a.id) } else start(a.id)
                })
                setOnClickListener { accountMenu(a) }
            }
            if (i > 0) list.addView(View(this).apply { setBackgroundColor(C.LINE) }, lp(MATCH, 1))
            list.addView(r)
        }
        summaryBox.addView(list)
    }

    // ======================================================== novidades (changelog)

    internal fun showChangelog(since: String?) {
        val list = Changelog.load(this)
        val current = Updater.currentName(this)
        val updated = since != null && list.any { it.versao == current }
        val tv = text(Changelog.render(list, since, current), 14f, C.TEXT2).apply {
            setLineSpacing(0f, 1.15f)
            setPadding(dp(22), dp(8), dp(22), dp(16))
            setTextIsSelectable(true)
        }
        dialog().setTitle(if (updated) "Atualizado para a v$current" else "Novidades")
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Fechar", null)
            .setOnDismissListener { st.lastSeenVersion = current; Store.save() }
            .show()
    }

    /** Depois de uma atualização, mostra as novidades uma vez. */
    private fun maybeShowChangelog() {
        val current = Updater.currentName(this)
        val last = st.lastSeenVersion
        when {
            last.isEmpty() && Store.accounts.isNotEmpty() -> showChangelog("0.4.2")
            last.isEmpty() -> { st.lastSeenVersion = current; Store.save() }
            Changelog.verNum(current) > Changelog.verNum(last) -> showChangelog(last)
        }
    }

    // ======================================================== atualização (GitHub)

    private fun checkUpdate(manual: Boolean) {
        Updater.check(this) { info, err ->
            if (info == null) { if (manual) toast("Não deu pra procurar atualização: $err"); return@check }
            updateInfo = if (info.available) info else null
            renderUpdateBar()
            if (manual && !info.available) toast("Você já está na versão mais nova (${Updater.currentName(this)})")
            if (manual && info.available) toast("Versão ${info.latest} disponível: toque na faixa verde no topo")
            if (info.available && st.notifiedVersion != info.latest) {
                st.notifiedVersion = info.latest
                Store.save()
                Alerts.send(this, "IdleBox ${info.latest} disponível", "Abra o IdleBox e toque na faixa verde no topo pra atualizar.",
                    notify = true, discord = "", tgToken = "", tgChat = "")
            }
        }
    }

    internal fun renderUpdateBar() {
        if (inPip || fullId != null) { updateBar.visibility = View.GONE; return }
        val info = updateInfo
        updateBar.visibility = if (info != null) View.VISIBLE else View.GONE
        if (info == null) return
        updateBarTitle.text = if (updating) "Baixando a versão ${info.latest}…" else "Nova versão ${info.latest} disponível"
        updateBarSub.text = if (updating) "o Android vai pedir pra confirmar a instalação" else "toque aqui pra atualizar agora"
    }

    /** Um toque na faixa verde: baixa e manda instalar (o Android pede pra confirmar). */
    private fun startUpdate() {
        val info = updateInfo ?: return
        if (updating) return
        if (!Updater.canInstall(this)) {
            toast("Libere \"instalar apps desconhecidos\" pro IdleBox e toque na faixa de novo")
            Updater.openInstallPermission(this)
            return
        }
        Store.writeNow()
        updating = true
        renderUpdateBar()
        Updater.install(this, info) { err ->
            updating = false
            renderUpdateBar()
            dialog().setTitle("A atualização não terminou")
                .setMessage("Motivo: $err\n\nO IdleBox continua na versão ${Updater.currentName(this)}, nada foi perdido. Você pode baixar a versão nova na página do GitHub.")
                .setNegativeButton("Fechar", null)
                .setPositiveButton("Abrir página de download") { _, _ ->
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/KrulTepesk/idlebox/releases/latest"))) } catch (_: Exception) { }
                }.show()
        }
    }

    // ======================================================== menus e formulários

    internal fun dialog(): AlertDialog.Builder = Dlg(this,
        if (Temas.atual.light) android.R.style.Theme_DeviceDefault_Light_Dialog_Alert else android.R.style.Theme_DeviceDefault_Dialog_Alert)

    internal fun toast(s: String) = Toast.makeText(this, I18n.tr(s), Toast.LENGTH_SHORT).show()

    fun accountMenu(a: Account) {
        val t = tiles[a.id]
        val on = t?.running == true
        val g = Store.game(a.gameId)
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (on) {
            items += "Recarregar" to { t?.reload(); Unit }
            items += "Otimizar agora" to { t?.let { optimize(it) }; Unit }
            items += (if (t?.muted == true) "Ativar som" else "Silenciar") to { t?.let { toggleMute(it) }; Unit }
        }
        g?.links?.forEach { l -> items += "Abrir ${l.name}" to { openLink(a, l) } }
        items += "Dados do jogo" to { showGameData(a) }
        if (on) items += "Acompanhar um número da tela" to { addField(a) }
        items += "Login salvo…" to { vaultMenu(a) }
        if (on) items += "Tela cheia" to { enterFull(a.id) }
        if (on) items += "Janela flutuante" to { enterFloating(a) }
        val idx = Store.accounts.indexOf(a)
        if (idx > 0) items += "Mover pra esquerda" to { moveAccount(a, -1) }
        if (idx >= 0 && idx < Store.accounts.size - 1) items += "Mover pra direita" to { moveAccount(a, 1) }
        items += "Reiniciar a cada… (${if (a.restartHours > 0) "${a.restartHours} h" else "nunca"})" to { askRestart(a) }
        items += "Histórico" to { showHistory(a) }
        items += "Renomear" to { askText("Renomear conta", a.name) { a.name = it; Store.save(); tiles[a.id]?.refreshHeader(); renderAll() } }
        val logoutMsg = if (Profiles.supported) "Apaga cookies e dados salvos dessa conta."
            else "Seu WebView é antigo e não separa logins: isso vai deslogar TODAS as contas."
        items += "Sair do login (apagar cookies)" to { confirm("Sair do login de ${a.name}?", logoutMsg) { logout(a) } }
        items += "Meu jogo não funciona" to { openReport(a) }
        items += "Apagar conta" to { confirm("Apagar ${a.name}?", "A conta será desligada e o login dela apagado.") { deleteAccount(a) } }
        items += (if (on) "Desligar" else "Ligar") to { if (on) stop(a.id) else start(a.id) }
        dialog().setTitle("${a.name} · ${g?.name ?: ""}")
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .show()
    }

    private fun addMenu() {
        val items = mutableListOf<Pair<String, () -> Unit>>()
        Store.games.forEach { g -> items += "Nova conta em ${g.name}" to { addAccount(g) } }
        Store.games.forEach { g -> items += "Editar ${g.name}" to { editGame(g) } }
        items += "Adicionar jogo" to { addGame() }
        dialog().setTitle("Adicionar").setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }

    private fun addAccount(g: Game) {
        val n = Store.accounts.count { it.gameId == g.id } + 1
        val a = Account(uid("c"), g.id, "Conta $n")
        Store.accounts.add(a)
        Store.save()
        start(a.id)
        select(a.id)
    }

    private fun logout(a: Account) {
        val was = tiles[a.id]?.running == true
        if (was) stop(a.id)
        handler.postDelayed({
            val ok = Profiles.delete(a.id)
            a.lastUrl = null
            Store.log(a, if (ok) "login apagado" else "não deu pra apagar o login agora")
            toast(if (ok) "Login apagado" else "Tente de novo em alguns segundos")
            if (was) start(a.id)
        }, 800)
    }

    private fun deleteAccount(a: Account) {
        stop(a.id)
        Cofre.delete(a.id)
        Store.accounts.remove(a)
        if (st.selected == a.id) st.selected = Store.accounts.firstOrNull()?.id
        Store.save()
        deleteProfileLater(a.id, 5)
        renderAll()
    }

    private fun deleteProfileLater(id: String, tries: Int) {
        handler.postDelayed({ if (!Profiles.delete(id) && tries > 1) deleteProfileLater(id, tries - 1) }, 1000)
    }

    private fun openLink(a: Account, l: Link) {
        // abre o atalho numa janela por cima, com o login desta conta
        val wv = android.webkit.WebView(this)
        Profiles.apply(wv, a.id)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.mediaPlaybackRequiresUserGesture = false
        Chrome.apply(wv.settings, false)
        wv.webViewClient = android.webkit.WebViewClient()
        wv.loadUrl(l.url)
        val box = FrameLayout(this).apply { addView(wv, FrameLayout.LayoutParams(MATCH, dp(560))) }
        val d = dialog().setTitle("${l.name} · ${a.name}").setView(box).setPositiveButton("Fechar", null).create()
        d.setOnDismissListener { wv.destroy() }
        d.show()
    }

    private fun showHistory(a: Account) {
        val lines = a.history.take(30).joinToString("\n\n") { "${it.t}  ${it.text}" }.ifEmpty { "Nada ainda." }
        dialog().setTitle("Histórico · ${a.name}").setMessage(lines).setPositiveButton("OK", null).show()
    }

    private fun askRestart(a: Account) {
        val opts = listOf(0, 2, 4, 6, 8, 12, 24)
        dialog().setTitle("Reiniciar ${a.name} a cada…")
            .setItems(opts.map { if (it == 0) "Nunca" else "$it horas" }.toTypedArray()) { _, i -> a.restartHours = opts[i]; Store.save() }
            .show()
    }

    internal fun confirm(title: String, msg: String, ok: () -> Unit) {
        dialog().setTitle(title).setMessage(msg).setNegativeButton("Cancelar", null).setPositiveButton("Confirmar") { _, _ -> ok() }.show()
    }

    // ---- campos de formulário
    internal fun field(label: String, value: String, hint: String = "", multi: Boolean = false, number: Boolean = false, secret: Boolean = false, uri: Boolean = false): Pair<View, EditText> {
        val et = EditText(this).apply {
            setText(value)
            this.hint = hint
            setTextColor(C.TEXT)
            setHintTextColor(C.MUTED)
            textSize = 14f
            background = bg(C.BG, 8f, context, C.LINE2)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = when {
                number -> InputType.TYPE_CLASS_NUMBER
                secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                multi -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                uri -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
            if (multi) { minLines = 2; maxLines = 5; gravity = Gravity.TOP }
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(4))
            addView(text(label, 12f, C.TEXT2).apply { setPadding(0, 0, 0, dp(6)) })
            addView(et, lp(MATCH, WRAP))
        }
        return box to et
    }

    internal fun switchRow(label: String, value: Boolean, hint: String = ""): Pair<View, Switch> {
        val sw = themedSwitch(value)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(label, 14f, C.TEXT))
                if (hint.isNotEmpty()) addView(text(hint, 11.5f, C.MUTED).apply { setPadding(0, dp(3), 0, 0) })
            }, lp(0, WRAP, 1f))
            addView(sw)
            setOnClickListener { sw.toggle() }
        }
        return row to sw
    }

    internal fun section(label: String): View = text(I18n.tr(label).toString().uppercase(), 11f, C.MUTED, true).apply {
        letterSpacing = 0.06f
        setPadding(0, dp(18), 0, dp(4))
    }

    internal fun form(vararg views: View): ScrollView = ScrollView(this).apply {
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
            views.forEach { addView(it, lp(MATCH, WRAP)) }
        })
    }

    internal fun askText(title: String, value: String, ok: (String) -> Unit) {
        val (box, et) = field("Nome", value)
        dialog().setTitle(title).setView(form(box)).setNegativeButton("Cancelar", null)
            .setPositiveButton("Salvar") { _, _ -> et.text.toString().trim().takeIf { it.isNotEmpty() }?.let(ok) }.show()
    }

    internal fun normUrl(u: String): String? {
        var s = u.trim()
        if (s.isEmpty()) return null
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
        val uri = Uri.parse(s)
        return if (uri.host.isNullOrEmpty()) null else s
    }

    private val catalog = listOf(
        "Ashensfall" to "https://ashensfall.com",
        "Cookie Clicker" to "https://orteil.dashnet.org/cookieclicker/",
        "Idle Pixel" to "https://idle-pixel.com",
        "Kittens Game" to "https://kittensgame.com/web/",
        "Trimps" to "https://trimps.github.io",
        "Paperclips" to "https://www.decisionproblem.com/paperclips/",
    )

    private fun addGame() {
        val (nameBox, nameEt) = field("Nome", "", "Ex.: Ashensfall")
        val (urlBox, urlEt) = field("Endereço do jogo", "", "ashensfall.com", uri = true)
        val (deskRow, deskSw) = switchRow("Versão de computador", true, "A maioria dos idle de navegador só funciona assim")
        val chipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        catalog.forEach { (n, u) ->
            chipsRow.addView(text(n, 12.5f, C.TEXT).apply {
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = ripple(bg(C.SURFACE2, 16f, context, C.LINE2))
                setOnClickListener { nameEt.setText(n); urlEt.setText(u) }
            }, lp(WRAP, WRAP).apply { marginEnd = dp(6) })
        }
        // (não reaproveitar chipScroll aqui: ele é a barra de contas da tela principal)
        val catalogScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chipsRow) }
        dialog().setTitle("Adicionar jogo")
            .setView(form(text("Atalhos", 12f, C.TEXT2).apply { setPadding(0, dp(4), 0, dp(6)) }, catalogScroll, nameBox, urlBox, deskRow))
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Adicionar") { _, _ ->
                val url = normUrl(urlEt.text.toString()) ?: return@setPositiveButton toast("Endereço inválido")
                val g = Game(uid("g"), nameEt.text.toString().trim().ifEmpty { Uri.parse(url).host ?: "Jogo" }, url, deskSw.isChecked)
                Store.games.add(g)
                Store.save()
                addAccount(g)
            }.show()
    }

    internal fun editGame(g: Game) {
        val (nameBox, nameEt) = field("Nome", g.name)
        val (urlBox, urlEt) = field("Endereço inicial", g.url, uri = true)
        val (deskRow, deskSw) = switchRow("Versão de computador", g.desktop, "Vale quando a conta reabrir")
        val (linksBox, linksEt) = field(
            "Atalhos (um por linha: Nome | endereço)", g.links.joinToString("\n") { "${it.name} | ${it.url}" },
            "Wiki | https://wiki.exemplo.com", multi = true,
        )
        val (wordsBox, wordsEt) = field("Textos que mostram que caiu (separados por vírgula)", g.dropWords, "ex.: você foi desconectado", multi = true)
        val (trigBox, trigEt) = field("Gatilhos de alerta (um por linha)", g.triggers, "inventário cheio\nvocê morreu\ncaptcha", multi = true)
        val trigHint = text("Quando um desses textos aparecer na tela de qualquer conta desse jogo, você recebe um alerta (com print, se ligado). O IdleBox só avisa, não joga por você.", 11.5f, C.MUTED).apply { setPadding(0, dp(4), 0, 0) }
        dialog().setTitle("Editar ${g.name}")
            .setView(form(nameBox, urlBox, deskRow, linksBox, wordsBox, trigBox, trigHint))
            .setNegativeButton("Cancelar", null)
            .setNeutralButton("Apagar jogo") { _, _ ->
                confirm("Apagar ${g.name}?", "Todas as contas desse jogo serão desligadas e o login delas apagado.") {
                    Store.accounts.filter { it.gameId == g.id }.forEach { deleteAccount(it) }
                    Store.games.remove(g); Store.save(); renderAll()
                }
            }
            .setPositiveButton("Salvar") { _, _ ->
                g.name = nameEt.text.toString().trim().ifEmpty { g.name }
                normUrl(urlEt.text.toString())?.let { g.url = it }
                g.desktop = deskSw.isChecked
                g.dropWords = wordsEt.text.toString().trim()
                g.triggers = trigEt.text.toString().trim()
                g.links = linksEt.text.toString().lines().mapNotNull { line ->
                    val parts = line.split("|").map { it.trim() }
                    val url = normUrl(parts.last()) ?: return@mapNotNull null
                    Link(if (parts.size > 1 && parts[0].isNotEmpty()) parts[0] else (Uri.parse(url).host ?: url), url)
                }.toMutableList()
                Store.save(); renderAll()
            }.show()
    }

    internal fun openSettings() {
        val (ecoRow, ecoSw) = switchRow("Modo econômico", st.eco, "Contas escondidas param de animar (o jogo continua)")
        val (adsRow, adsSw) = switchRow("Bloquear anúncios", st.blockAds)
        val (muteRow, muteSw) = switchRow("Silenciar tudo", st.muteAll)
        val (wakeRow, wakeSw) = switchRow("Manter o processador acordado", st.keepAwake, "Mais garantia com a tela desligada, gasta mais bateria")
        val (memBox, memEt) = field("Otimizar sozinho quando a memória livre do celular ficar abaixo de (MB, 0 = nunca)", st.lowMemMb.toString(), number = true)
        val (watchRow, watchSw) = switchRow("Vigia de queda", st.watch, "Recarrega e, se precisar, reabre contas travadas ou caídas")
        val (secBox, secEt) = field("Verificar a cada (segundos)", st.watchSec.toString(), number = true)
        val (wordsBox, wordsEt) = field("Textos que indicam queda (todos os jogos)", st.dropWords, multi = true)
        val (notifRow, notifSw) = switchRow("Notificação no celular", st.alertNotify)
        val (eachRow, eachSw) = switchRow("Avisar a cada queda", st.alertEachDrop, "Desligado: só avisa quando a conta não volta sozinha")
        val (discBox, discEt) = field("Webhook do Discord (opcional)", st.discord, "https://discord.com/api/webhooks/...", secret = true, uri = true)
        val (tgtBox, tgtEt) = field("Telegram: token do bot (opcional)", st.tgToken, "123456:ABC...", secret = true)
        val (tgcBox, tgcEt) = field("Telegram: seu chat id", st.tgChat, "123456789", number = true)
        val test = pillButton("Enviar alerta de teste", R.drawable.ic_bell) {
            val err = Alerts.validate(discEt.text.toString(), tgtEt.text.toString())
            if (err != null) toast(err) else {
                Alerts.send(this, "Teste do IdleBox", "Se você está vendo isso, os alertas estão funcionando.",
                    notifSw.isChecked, discEt.text.toString(), tgtEt.text.toString(), tgcEt.text.toString())
                toast("Alerta de teste enviado")
            }
        }
        val pm = getSystemService(PowerManager::class.java)
        val battery = pillButton(
            if (pm.isIgnoringBatteryOptimizations(packageName)) "Otimização de bateria: liberado" else "Liberar da otimização de bateria",
            R.drawable.ic_shield,
        ) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        val updateRow = pillButton("Procurar atualização", R.drawable.ic_download) { checkUpdate(true) }
        val newsRow = pillButton("Ver novidades de cada versão", R.drawable.ic_news) { showChangelog(null) }
        val profileInfo = text(
            if (Profiles.supported) "Login separado por conta: ativo." else "Seu Android System WebView é antigo: as contas dividem o mesmo login. Atualize na Play Store.",
            12f, if (Profiles.supported) C.TEXT2 else C.WARN_TEXT,
        ).apply { setPadding(0, dp(10), 0, 0) }
        var dlg: AlertDialog? = null
        val themeRow = pillButton("Visual: ${Temas.atual.nome} (trocar)", R.drawable.ic_palette) { dlg?.dismiss(); openThemes() }
        val langRow = pillButton("Idioma: ${I18n.nomeDe(st.lang)}", R.drawable.ic_news) { dlg?.dismiss(); openLang() }
        val googleRow = pillButton("Login com Google: ${Chrome.modeName(st.googleUA)}", R.drawable.ic_key) { dlg?.dismiss(); openGoogleMode() }
        val (shotRow, shotSw) = switchRow("Mandar print da conta junto", st.alertShot, "Vale pro Discord e pro Telegram (gatilhos e quedas que precisam de você)")
        val schedRow = pillButton("Agendador (${Store.schedule.size} regra(s))", R.drawable.ic_timer) { dlg?.dismiss(); openSchedule() }
        val presetRow = pillButton("Arranjos salvos (${Store.presets.size})", R.drawable.ic_layers) { dlg?.dismiss(); openPresets() }
        val expRow = pillButton("Exportar configurações", R.drawable.ic_download) { dlg?.dismiss(); exportCfg() }
        val impRow = pillButton("Importar configurações", R.drawable.ic_upload) { dlg?.dismiss(); importCfg() }
        val repRow = pillButton("Meu jogo não funciona", R.drawable.ic_bug) { dlg?.dismiss(); openReport(selectedId?.let { Store.acc(it) }) }

        fun gap(v: View) = v.apply { layoutParams = lp(MATCH, WRAP).apply { topMargin = dp(6) } }
        dlg = dialog().setTitle("Configurações")
            .setView(form(
                section("Aparência"), gap(themeRow), gap(langRow),
                section("Automação"), gap(schedRow), gap(presetRow),
                section("Desempenho"), ecoRow, adsRow, muteRow, wakeRow, memBox, battery,
                section("Login com Google"), gap(googleRow),
                text("Se o Google disser que o navegador ou app pode não ser seguro, troque o disfarce aqui e tente de novo. Depois de entrar, pode voltar pro padrão.", 12f, C.TEXT2).apply { setPadding(0, dp(6), 0, 0) },
                section("Vigia de queda"), watchRow, secBox, wordsBox,
                section("Alertas"), notifRow, eachRow, shotRow, discBox, tgtBox, tgcBox, test,
                section("Backup e ajuda"), gap(expRow), gap(impRow), gap(repRow),
                section("Versão ${Updater.currentName(this)}"), updateRow, newsRow,
                profileInfo,
            ))
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Salvar") { _, _ ->
                val err = Alerts.validate(discEt.text.toString(), tgtEt.text.toString())
                if (err != null) toast(err)
                val muteChanged = st.muteAll != muteSw.isChecked
                val ecoChanged = st.eco != ecoSw.isChecked
                st.eco = ecoSw.isChecked
                st.blockAds = adsSw.isChecked
                st.muteAll = muteSw.isChecked
                if (st.keepAwake != wakeSw.isChecked) { st.keepAwake = wakeSw.isChecked; lastServiceCount = -1 }
                st.lowMemMb = memEt.text.toString().toIntOrNull()?.coerceIn(0, 8000) ?: st.lowMemMb
                st.watch = watchSw.isChecked
                st.watchSec = secEt.text.toString().toIntOrNull()?.coerceIn(10, 600) ?: st.watchSec
                st.dropWords = wordsEt.text.toString().trim()
                st.alertNotify = notifSw.isChecked
                st.alertEachDrop = eachSw.isChecked
                st.alertShot = shotSw.isChecked
                if (err == null) { st.discord = discEt.text.toString().trim(); st.tgToken = tgtEt.text.toString().trim() }
                st.tgChat = tgcEt.text.toString().trim()
                Store.save()
                if (muteChanged) tiles.values.forEach { it.applyMute() }
                if (ecoChanged) tileLayout.refresh()
                updateService()
                toast("Configurações salvas")
            }.show()
    }
}
