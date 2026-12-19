package com.krul.idlebox

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.math.ceil
import kotlin.math.sqrt

/** Perfis do WebView: cada conta tem cookies/login/armazenamento separados. */
object Profiles {
    val supported: Boolean by lazy { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }
    fun name(id: String) = "acc-$id"

    fun apply(wv: WebView, id: String) {
        if (!supported) return
        ProfileStore.getInstance().getOrCreateProfile(name(id))
        WebViewCompat.setProfile(wv, name(id))
    }

    fun cookies(id: String): CookieManager =
        if (supported) ProfileStore.getInstance().getOrCreateProfile(name(id)).cookieManager else CookieManager.getInstance()

    /** Apaga login/cookies da conta. A conta precisa estar desligada. */
    fun delete(id: String): Boolean {
        return if (supported) {
            try { ProfileStore.getInstance().deleteProfile(name(id)) } catch (_: Exception) { false }
        } else {
            CookieManager.getInstance().removeAllCookies(null)
            WebStorage.getInstance().deleteAllData()
            true
        }
    }
}

object AdBlock {
    private val hosts = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "google-analytics.com", "adnxs.com", "taboola.com", "outbrain.com", "criteo.com", "criteo.net",
        "amazon-adsystem.com", "popads.net", "propellerads.com", "adsterra.com", "hotjar.com",
        "moatads.com", "pubmatic.com", "rubiconproject.com", "openx.net", "scorecardresearch.com",
        "exoclick.com", "juicyads.com", "adform.net", "media.net", "unityads.unity3d.com", "applovin.com",
    )
    fun blocked(host: String): Boolean = hosts.any { host == it || host.endsWith(".$it") }
    val empty: WebResourceResponse get() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
}

/** Script injetado no começo de cada página: permite silenciar o jogo (WebView não tem botão de mudo). */
const val MUTE_JS = """(function(){if(window.__idlebox||/(^|\.)(google\.[a-z.]+|gstatic\.com|googleusercontent\.com)$/.test(location.hostname))return;var K=window.__idlebox={muted:false,ctx:[],media:[]};
var AC=window.AudioContext||window.webkitAudioContext;
if(AC){var W=function(){var c=new (Function.prototype.bind.apply(AC,[null].concat([].slice.call(arguments))))();K.ctx.push(c);if(K.muted){try{c.suspend()}catch(e){}}return c;};
W.prototype=AC.prototype;window.AudioContext=W;window.webkitAudioContext=W;}
var P=HTMLMediaElement.prototype.play;HTMLMediaElement.prototype.play=function(){if(K.media.indexOf(this)<0)K.media.push(this);if(K.muted)this.muted=true;return P.apply(this,arguments);};
window.__idleboxSetMute=function(m){K.muted=m;var all=K.media.concat([].slice.call(document.querySelectorAll('audio,video')));
all.forEach(function(e){e.muted=m});K.ctx.forEach(function(c){try{m?c.suspend():c.resume()}catch(e){}});};})();"""

class Probe(
    val alive: Boolean, val online: Boolean = true, val hit: String? = null,
    /** gatilhos de alerta que apareceram na tela */
    val triggers: List<String> = emptyList(),
    /** dados do jogo lidos da tela (nome -> texto) */
    val fields: Map<String, String> = emptyMap(),
    /** tem um campo de senha vazio na tela (tela de login) */
    val loginForm: Boolean = false,
)

/** Uma conta: cabeçalho + WebView com o perfil dela. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
/**
 * Guarda os navegadores das contas quando a tela do app é fechada pelo Android (ou tirada dos
 * recentes) mas o app continua vivo pelo serviço em primeiro plano: o jogo segue rodando e, quando
 * o app abre de novo, o mesmo navegador volta pra tela, sem recarregar o jogo.
 */
object WebPool {
    class Kept(val wv: WebView, val startedAt: Long, val lastOpt: Long)
    val kept = HashMap<String, Kept>()

    fun clear() {
        kept.values.forEach { try { it.wv.destroy() } catch (_: Exception) { } }
        kept.clear()
    }
}

class Tile(private val act: MainActivity, val acc: Account) : LinearLayout(act) {
    var webView: WebView? = null
        private set
    var running = false
    var startedAt = 0L
    var lastOpt = 0L
    var state: String? = null
    var muted = false
    var shown = true

    // vigia
    var wLast = 0L
    var wBusy = false
    var wFails = 0
    var wDownSince = 0L
    var wAttempts = 0
    var wAlerted = false
    var wOffline = false

    // dados do jogo, gatilhos e login
    val vals = HashMap<String, Valor>()
    val trigLast = HashMap<String, Long>()
    var lastFill = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val header = LinearLayout(act)
    private lateinit var nameTv: TextView
    private lateinit var badge: TextView
    private lateinit var statusDot: View
    private lateinit var muteBtn: FrameLayout
    private lateinit var optBtn: FrameLayout
    private lateinit var fullBtn: FrameLayout
    val body = FrameLayout(act)
    /** botãozinho pra sair da tela cheia */
    private var exitFull: View? = null
    var full = false
        private set

    init {
        orientation = VERTICAL
        header.orientation = HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setOnClickListener { act.select(acc.id) }
        buildHeader()
        addView(header, lp(MATCH, dp(40)))
        body.setBackgroundColor(C.GAME_BG)
        addView(body, lp(MATCH, 0, 1f))
        body.addView(act.text("carregando…", 13f, C.MUTED).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(MATCH, MATCH))
        refreshHeader()
    }

    private fun buildHeader() {
        header.removeAllViews()
        header.setPadding(dp(10), 0, dp(2), 0)
        header.setBackgroundColor(C.SURFACE)
        statusDot = act.dot(C.OK)
        header.addView(statusDot)
        header.addView(act.avatar(iniciais(acc.name), 18, corDe(acc.id), Color.parseColor("#0B0D18")).apply {
            (layoutParams as LayoutParams).marginStart = dp(8)
        })
        nameTv = act.text(acc.name, 13f, C.TEXT, true).apply {
            maxLines = 1
            layoutParams = lp(WRAP, WRAP).apply { marginStart = dp(8) }
        }
        header.addView(nameTv)
        badge = act.text("", 11f, C.TEXT2, true).apply {
            setPadding(dp(6), dp(2), dp(6), dp(2))
            layoutParams = lp(WRAP, WRAP).apply { marginStart = dp(8) }
        }
        header.addView(badge)
        header.addView(View(act), lp(0, 1, 1f))
        header.addView(act.iconButton(R.drawable.ic_refresh, "Recarregar", sizeDp = 34, iconDp = 16) { reload() })
        muteBtn = act.iconButton(R.drawable.ic_volume, "Som", sizeDp = 34, iconDp = 16) { act.toggleMute(this) }
        header.addView(muteBtn)
        optBtn = act.iconButton(R.drawable.ic_gauge, "Otimizar", sizeDp = 34, iconDp = 16) { act.optimize(this) }
        header.addView(optBtn)
        fullBtn = act.iconButton(R.drawable.ic_focus, "Tela cheia", sizeDp = 34, iconDp = 16) { act.enterFull(acc.id) }
        header.addView(fullBtn)
        header.addView(act.iconButton(R.drawable.ic_more, "Mais", sizeDp = 34, iconDp = 16) { act.accountMenu(acc) })
    }

    /** Quadro estreito (grade no celular): esconde botões que não cabem; ficam no menu "Mais". */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { applyNarrow(w) }
    }

    fun applyNarrow(w: Int) {
        val narrow = w in 1 until dp(250)
        val tiny = w in 1 until dp(235)
        muteBtn.visibility = if (narrow) GONE else VISIBLE
        optBtn.visibility = if (narrow) GONE else VISIBLE
        fullBtn.visibility = if (tiny) GONE else VISIBLE
        badge.visibility = if (tiny || !running) GONE else VISIBLE
    }

    /** Recria o cabeçalho com as cores do tema novo (a conta continua aberta). */
    fun restyle() {
        buildHeader()
        body.setBackgroundColor(C.GAME_BG)
        refreshHeader()
        applyNarrow(width)
    }

    /** Tela cheia: some o cabeçalho e aparece um botãozinho discreto pra sair. */
    fun setFull(on: Boolean) {
        full = on
        header.visibility = if (on) GONE else VISIBLE
        if (on && exitFull == null) {
            exitFull = act.iconButton(R.drawable.ic_x, "Sair da tela cheia", sizeDp = 34, iconDp = 16) { act.exitFull() }.apply {
                alpha = 0.45f
                background = bg(0x99000000.toInt(), 17f, context)
            }
        }
        exitFull?.let { b ->
            (b.parent as? ViewGroup)?.removeView(b)
            if (on) body.addView(b, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(6), dp(6), 0) })
        }
    }

    fun setGridStyle(grid: Boolean) {
        background = if (grid) bg(C.BG, 12f, context, if (act.selectedId == acc.id) C.ACCENT_LINE else C.LINE, if (Temas.atual.id == "pixel") 3f else 1f) else null
        val pad = if (grid) dp(if (Temas.atual.id == "pixel") 3 else 1) else 0
        setPadding(pad, pad, pad, pad)
        clipToOutline = grid
    }

    fun refreshHeader() {
        nameTv.text = acc.name
        val down = wDownSince > 0 || wOffline
        val (txt, fg, bgc) = when {
            state != null -> Triple("$state…", C.WARN_TEXT, alpha(C.WARN, 0x1F))
            wOffline -> Triple("sem internet", C.BAD_TEXT, alpha(C.BAD, 0x24))
            wDownSince > 0 -> Triple("recuperando…", C.BAD_TEXT, alpha(C.BAD, 0x24))
            else -> Triple(fmtDur(System.currentTimeMillis() - startedAt), C.TEXT2, alpha(C.TEXT, 0x0D))
        }
        badge.text = I18n.tr(txt)
        badge.setTextColor(fg)
        badge.background = bg(bgc, 6f, context)
        badge.visibility = if (running && width !in 1 until dp(235)) VISIBLE else GONE
        (statusDot.background as? android.graphics.drawable.GradientDrawable)?.setColor(if (state != null || down) C.WARN else C.OK)
        val m = muted || Store.settings.muteAll
        muteBtn.setIcon(if (m) R.drawable.ic_volume_x else R.drawable.ic_volume, if (m) C.ACCENT else C.TEXT2)
    }

    // ---------- WebView ----------

    fun open() {
        val g = Store.game(acc.gameId) ?: return
        destroyWebView()
        WebPool.kept.remove(acc.id)?.let { k ->
            // o app tinha fechado a tela mas o jogo continuou rodando: traz o mesmo navegador de volta
            (k.wv.context as? MutableContextWrapper)?.baseContext = act
            (k.wv.parent as? ViewGroup)?.removeView(k.wv)
            configureClients(k.wv)
            body.removeAllViews()
            body.addView(k.wv, FrameLayout.LayoutParams(MATCH, MATCH))
            webView = k.wv
            startedAt = k.startedAt
            lastOpt = k.lastOpt
            state = null
            k.wv.onResume()
            applyMute()
            if (act.isDebuggable()) android.util.Log.i("IdleBoxTest", "conta ${acc.id} voltou sem recarregar")
            return
        }
        val wv = WebView(MutableContextWrapper(act))
        Profiles.apply(wv, acc.id) // tem que ser antes de qualquer carregamento
        configure(wv, g)
        body.removeAllViews()
        body.addView(wv, FrameLayout.LayoutParams(MATCH, MATCH))
        webView = wv
        if (!shown && Store.settings.eco) wv.onPause()
        wv.loadUrl(acc.lastUrl ?: g.url)
    }

    /** A tela do app vai fechar mas o app continua: guarda o navegador rodando (o jogo não para). */
    fun detachToPool() {
        val wv = webView ?: return
        webView = null
        body.removeView(wv)
        (wv.context as? MutableContextWrapper)?.baseContext = act.applicationContext
        val id = acc.id
        wv.webChromeClient = WebChromeClient()
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (!Store.settings.blockAds) return null
                val host = request.url.host ?: return null
                return if (AdBlock.blocked(host)) AdBlock.empty else null
            }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                WebPool.kept.remove(id)
                view.destroy()
                return true
            }
        }
        WebPool.kept[id] = WebPool.Kept(wv, startedAt, lastOpt)
    }

    private fun configure(wv: WebView, g: Game) {
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.loadWithOverviewMode = g.desktop
        s.useWideViewPort = g.desktop
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.setSupportMultipleWindows(false)
        s.javaScriptCanOpenWindowsAutomatically = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        Chrome.apply(wv, g.desktop) // disfarce pro login do Google não bloquear por ser app
        if (g.desktop && Store.settings.googleUA == "auto") s.userAgentString = desktopUA(WebSettings.getDefaultUserAgent(act))
        Profiles.cookies(acc.id).setAcceptThirdPartyCookies(wv, true)
        wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        wv.setBackgroundColor(C.GAME_BG)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(wv, MUTE_JS, setOf("*"))
        }
        configureClients(wv)
    }

    private fun configureClients(wv: WebView) {
        wv.webChromeClient = WebChromeClient()
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (!Store.settings.blockAds) return null
                val host = request.url.host ?: return null
                return if (AdBlock.blocked(host)) AdBlock.empty else null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme ?: return false
                if (scheme == "http" || scheme == "https") return false
                // links de outros apps (discord://, intent://, market://...)
                try { act.startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: Exception) { }
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (view != webView) return
                if (url != null && url.startsWith("http")) { acc.lastUrl = url; Store.save() }
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) view.evaluateJavascript(MUTE_JS, null)
                applyMute()
                if (state == "abrindo") { state = null; refreshHeader(); act.refreshChips() }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // o processo do navegador morreu (falta de memória etc.): reabre a conta sem derrubar o app
                if (view == webView) {
                    webView = null
                    act.onRendererGone(this@Tile, detail.didCrash())
                }
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
                return true
            }
        }
    }

    private fun desktopUA(ua: String): String {
        val chrome = Regex("Chrome/([\\d.]+)").find(ua)?.groupValues?.get(1) ?: "131.0.0.0"
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome Safari/537.36"
    }

    fun applyMute() {
        val m = muted || Store.settings.muteAll
        webView?.evaluateJavascript("window.__idleboxSetMute&&window.__idleboxSetMute($m)", null)
        refreshHeader()
    }

    fun reload() { webView?.reload() }

    /** Visível ou não. No modo econômico, contas escondidas param de animar (o JS continua). */
    fun applyShown(v: Boolean) {
        shown = v
        val wv = webView ?: return
        if (v || !Store.settings.eco) wv.onResume() else wv.onPause()
    }

    fun destroyWebView() {
        val wv = webView ?: return
        webView = null
        body.removeView(wv)
        wv.stopLoading()
        wv.destroy()
    }

    fun canGoBack() = webView?.canGoBack() == true
    fun goBack() { webView?.goBack() }

    /** Cutuca a página: responde? tem internet? apareceu texto de queda ou gatilho? lê os dados do jogo e vê se está na tela de login. */
    fun probe(words: List<String>, triggers: List<String>, fields: List<Campo>, cb: (Probe) -> Unit) {
        val wv = webView ?: return cb(Probe(alive = false))
        if (Chrome.isGoogle(wv.url)) return cb(Probe(alive = true)) // na página do Google não roda script nosso
        var done = false
        val timeout = Runnable { if (!done) { done = true; cb(Probe(alive = false)) } }
        handler.postDelayed(timeout, 8000)
        val fs = JSONArray().apply { fields.forEach { put(JSONObject().put("name", it.name).put("sel", it.sel)) } }
        val js = "(function(){try{var t=((document.body&&document.body.innerText)||'').slice(0,30000).toLowerCase();" +
            "var k=${JSONArray(words)},h=null;for(var i=0;i<k.length;i++){if(t.indexOf(k[i])>=0){h=k[i];break;}}" +
            "var g=${JSONArray(triggers)},th=[];for(var j=0;j<g.length;j++){if(t.indexOf(g[j])>=0)th.push(g[j]);}" +
            "var fs=$fs,fv={};for(var m=0;m<fs.length;m++){try{var e=document.querySelector(fs[m].sel);" +
            "if(e)fv[fs[m].name]=((e.innerText||e.textContent||'')+'').trim().slice(0,100);}catch(x){}}" +
            "var lf=[].slice.call(document.querySelectorAll('input[type=password]')).some(function(e){return e.offsetParent!==null&&!e.value});" +
            "return JSON.stringify({o:navigator.onLine,h:h,g:th,f:fv,l:lf});}catch(e){return JSON.stringify({o:true,h:null,g:[],f:{},l:false});}})()"
        wv.evaluateJavascript(js) { res ->
            if (done) return@evaluateJavascript
            done = true
            handler.removeCallbacks(timeout)
            try {
                val inner = JSONArray("[$res]").optString(0, "{}")
                val o = JSONObject(inner)
                val tr = o.optJSONArray("g")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
                val fv = HashMap<String, String>()
                o.optJSONObject("f")?.let { f -> f.keys().forEach { k -> fv[k] = f.optString(k) } }
                cb(Probe(true, o.optBoolean("o", true), if (o.isNull("h")) null else o.optString("h"), tr, fv, o.optBoolean("l")))
            } catch (_: Exception) {
                cb(Probe(true))
            }
        }
    }

    /** Roda um JS na página e devolve o texto (ou null se não respondeu em [timeoutMs]). */
    fun evalText(js: String, timeoutMs: Long = 5000, cb: (String?) -> Unit) {
        if (Chrome.isGoogle(webView?.url)) return cb(null) // na página do Google não roda script nosso
        val wv = webView ?: return cb(null)
        var done = false
        val timeout = Runnable { if (!done) { done = true; cb(null) } }
        handler.postDelayed(timeout, timeoutMs)
        wv.evaluateJavascript(js) { res ->
            if (done) return@evaluateJavascript
            done = true
            handler.removeCallbacks(timeout)
            cb(try { JSONArray("[$res]").optString(0, "") } catch (_: Exception) { res })
        }
    }
}

/** Organiza as contas: em abas (uma por vez, tela cheia) ou em grade. */
class TileLayout(ctx: Context) : ViewGroup(ctx) {
    var grid = false
    var selectedId: String? = null
    /** só mostra a conta escolhida (janela flutuante) */
    var only: Boolean = false
    private val gap get() = context.dp(Temas.atual.gap)

    fun tiles(): List<Tile> = (0 until childCount).map { getChildAt(it) as Tile }

    fun refresh() {
        for (t in tiles()) {
            val show = (grid && !only) || t.acc.id == selectedId
            t.visibility = if (show) VISIBLE else INVISIBLE
            t.setGridStyle(grid && !only)
            t.applyShown(show)
        }
        requestLayout()
    }

    private fun rects(w: Int, h: Int): List<Rect> {
        val n = childCount
        if (!grid || only || n == 0) return List(n) { Rect(0, 0, w, h) }
        if (Temas.atual.bento && n >= 3) return bento(w, h)
        val cols = if (w > h) ceil(sqrt(n.toDouble())).toInt() else if (n <= 2) 1 else 2
        val rows = ceil(n / cols.toDouble()).toInt()
        val cw = (w - gap * (cols + 1)) / cols
        val ch = (h - gap * (rows + 1)) / rows
        return List(n) { i ->
            val c = i % cols; val r = i / cols
            val x = gap + c * (cw + gap); val y = gap + r * (ch + gap)
            Rect(x, y, x + cw, y + ch)
        }
    }

    /** Bento: a conta escolhida fica grande e as outras em volta. */
    private fun bento(w: Int, h: Int): List<Rect> {
        val ts = tiles()
        val bigIdx = ts.indexOfFirst { it.acc.id == selectedId }.let { if (it < 0) 0 else it }
        val others = ts.indices.filter { it != bigIdx }
        val out = arrayOfNulls<Rect>(ts.size)
        if (h >= w) {
            // em pé: grande em cima, as outras em 2 colunas embaixo
            val bigH = ((h - gap * 3) * 0.58).toInt()
            out[bigIdx] = Rect(gap, gap, w - gap, gap + bigH)
            val cols = if (others.size == 1) 1 else 2
            val rows = ceil(others.size / cols.toDouble()).toInt()
            val top = gap * 2 + bigH
            val cw = (w - gap * (cols + 1)) / cols
            val ch = (h - top - gap * rows) / rows
            others.forEachIndexed { i, idx ->
                val c = i % cols; val r = i / cols
                val x = gap + c * (cw + gap); val y = top + r * (ch + gap)
                out[idx] = Rect(x, y, x + cw, y + ch)
            }
        } else {
            // deitado: grande à esquerda, as outras numa coluna à direita
            val bigW = ((w - gap * 3) * 0.64).toInt()
            out[bigIdx] = Rect(gap, gap, gap + bigW, h - gap)
            val left = gap * 2 + bigW
            val cols = if (others.size > 3) 2 else 1
            val rows = ceil(others.size / cols.toDouble()).toInt()
            val cw = (w - left - gap * cols) / cols
            val ch = (h - gap * (rows + 1)) / rows
            others.forEachIndexed { i, idx ->
                val c = i % cols; val r = i / cols
                val x = left + c * (cw + gap); val y = gap + r * (ch + gap)
                out[idx] = Rect(x, y, x + cw, y + ch)
            }
        }
        return out.map { it ?: Rect(0, 0, 0, 0) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val rs = rects(w, h)
        tiles().forEachIndexed { i, t ->
            t.measure(MeasureSpec.makeMeasureSpec(rs[i].width(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(rs[i].height(), MeasureSpec.EXACTLY))
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val rs = rects(width, height)
        tiles().forEachIndexed { i, tile -> tile.layout(rs[i].left, rs[i].top, rs[i].right, rs[i].bottom) }
    }
}
