package com.krul.idlebox

import android.annotation.SuppressLint
import android.content.Context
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
const val MUTE_JS = """(function(){if(window.__idlebox)return;var K=window.__idlebox={muted:false,ctx:[],media:[]};
var AC=window.AudioContext||window.webkitAudioContext;
if(AC){var W=function(){var c=new (Function.prototype.bind.apply(AC,[null].concat([].slice.call(arguments))))();K.ctx.push(c);if(K.muted){try{c.suspend()}catch(e){}}return c;};
W.prototype=AC.prototype;window.AudioContext=W;window.webkitAudioContext=W;}
var P=HTMLMediaElement.prototype.play;HTMLMediaElement.prototype.play=function(){if(K.media.indexOf(this)<0)K.media.push(this);if(K.muted)this.muted=true;return P.apply(this,arguments);};
window.__idleboxSetMute=function(m){K.muted=m;var all=K.media.concat([].slice.call(document.querySelectorAll('audio,video')));
all.forEach(function(e){e.muted=m});K.ctx.forEach(function(c){try{m?c.suspend():c.resume()}catch(e){}});};})();"""

class Probe(val alive: Boolean, val online: Boolean = true, val hit: String? = null)

/** Uma conta: cabeçalho + WebView com o perfil dela. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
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

    private val handler = Handler(Looper.getMainLooper())
    private val header = LinearLayout(act)
    private val nameTv: TextView
    private val badge: TextView
    private val statusDot: View
    private val muteBtn: FrameLayout
    val body = FrameLayout(act)

    init {
        orientation = VERTICAL
        header.orientation = HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(10), 0, dp(2), 0)
        header.setBackgroundColor(C.SURFACE)
        statusDot = act.dot(C.OK)
        header.addView(statusDot)
        header.addView(act.avatar(Store.game(acc.gameId)?.name ?: "?", 18).apply {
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
        header.addView(act.iconButton(R.drawable.ic_sparkles, "Otimizar", sizeDp = 34, iconDp = 16) { act.optimize(this) })
        header.addView(act.iconButton(R.drawable.ic_more, "Mais", sizeDp = 34, iconDp = 16) { act.accountMenu(acc) })
        header.setOnClickListener { act.select(acc.id) }
        addView(header, lp(MATCH, dp(40)))
        body.setBackgroundColor(Color.BLACK)
        addView(body, lp(MATCH, 0, 1f))
        body.addView(act.text("carregando…", 13f, C.MUTED).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(MATCH, MATCH))
        refreshHeader()
    }

    fun setGridStyle(grid: Boolean) {
        background = if (grid) bg(C.BG, 12f, context, if (act.selectedId == acc.id) Color.parseColor("#8C8B5CF6") else C.LINE) else null
        val pad = if (grid) dp(1) else 0
        setPadding(pad, pad, pad, pad)
        clipToOutline = grid
    }

    fun refreshHeader() {
        nameTv.text = acc.name
        val down = wDownSince > 0 || wOffline
        val (txt, fg, bgc) = when {
            state != null -> Triple("$state…", Color.parseColor("#FCD34D"), Color.parseColor("#1FF59E0B"))
            wOffline -> Triple("sem internet", Color.parseColor("#FCA5A5"), Color.parseColor("#24EF4444"))
            wDownSince > 0 -> Triple("recuperando…", Color.parseColor("#FCA5A5"), Color.parseColor("#24EF4444"))
            else -> Triple(fmtDur(System.currentTimeMillis() - startedAt), C.TEXT2, Color.parseColor("#0DFFFFFF"))
        }
        badge.text = txt
        badge.setTextColor(fg)
        badge.background = bg(bgc, 6f, context)
        badge.visibility = if (running) VISIBLE else GONE
        (statusDot.background as? android.graphics.drawable.GradientDrawable)?.setColor(if (state != null || down) C.WARN else C.OK)
        val m = muted || Store.settings.muteAll
        muteBtn.setIcon(if (m) R.drawable.ic_volume_x else R.drawable.ic_volume, if (m) C.ACCENT else C.TEXT2)
    }

    // ---------- WebView ----------

    fun open() {
        val g = Store.game(acc.gameId) ?: return
        destroyWebView()
        val wv = WebView(act)
        Profiles.apply(wv, acc.id) // tem que ser antes de qualquer carregamento
        configure(wv, g)
        body.removeAllViews()
        body.addView(wv, FrameLayout.LayoutParams(MATCH, MATCH))
        webView = wv
        if (!shown && Store.settings.eco) wv.onPause()
        wv.loadUrl(acc.lastUrl ?: g.url)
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
        if (g.desktop) s.userAgentString = desktopUA(s.userAgentString)
        Profiles.cookies(acc.id).setAcceptThirdPartyCookies(wv, true)
        wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        wv.setBackgroundColor(Color.BLACK)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(wv, MUTE_JS, setOf("*"))
        }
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

    /** Cutuca a página: responde? tem internet? apareceu texto de queda? */
    fun probe(words: List<String>, cb: (Probe) -> Unit) {
        val wv = webView ?: return cb(Probe(alive = false))
        var done = false
        val timeout = Runnable { if (!done) { done = true; cb(Probe(alive = false)) } }
        handler.postDelayed(timeout, 8000)
        val js = "(function(){try{var t=((document.body&&document.body.innerText)||'').slice(0,30000).toLowerCase();" +
            "var k=${JSONArray(words)},h=null;for(var i=0;i<k.length;i++){if(t.indexOf(k[i])>=0){h=k[i];break;}}" +
            "return JSON.stringify({o:navigator.onLine,h:h});}catch(e){return JSON.stringify({o:true,h:null});}})()"
        wv.evaluateJavascript(js) { res ->
            if (done) return@evaluateJavascript
            done = true
            handler.removeCallbacks(timeout)
            try {
                val inner = JSONArray("[$res]").optString(0, "{}")
                val o = JSONObject(inner)
                cb(Probe(true, o.optBoolean("o", true), if (o.isNull("h")) null else o.optString("h")))
            } catch (_: Exception) {
                cb(Probe(true))
            }
        }
    }
}

/** Organiza as contas: em abas (uma por vez, tela cheia) ou em grade. */
class TileLayout(ctx: Context) : ViewGroup(ctx) {
    var grid = false
    var selectedId: String? = null
    private val gap = ctx.dp(6)

    fun tiles(): List<Tile> = (0 until childCount).map { getChildAt(it) as Tile }

    fun refresh() {
        for (t in tiles()) {
            val show = grid || t.acc.id == selectedId
            t.visibility = if (show) VISIBLE else INVISIBLE
            t.setGridStyle(grid)
            t.applyShown(show)
        }
        requestLayout()
    }

    private fun rects(w: Int, h: Int): List<Rect> {
        val n = childCount
        if (!grid || n == 0) return List(n) { Rect(0, 0, w, h) }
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
