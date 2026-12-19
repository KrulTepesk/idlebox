package com.krul.idlebox

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * O Google bloqueia o login ("Esse navegador ou app pode não ser seguro") quando percebe que a
 * página está dentro de um app (WebView). Ele junta vários sinais e dá uma nota de risco; aqui
 * escondemos os que dá pra esconder:
 *  - a identificação do navegador (user agent) com "; wv" e "Version/4.0";
 *  - o cabeçalho X-Requested-With com o nome do app;
 *  - as "client hints" com a marca "Android WebView";
 *  - os scripts do IdleBox (mudo, leitura da tela) não rodam nas páginas do Google;
 *  - opcional: o objeto window.chrome, que o Chrome de verdade tem e o WebView não.
 * Como não dá pra saber qual combinação o Google aceita, a pessoa escolhe o disfarce em
 * Configurações > Login com Google e testa.
 */
object Chrome {
    /** id, nome, explicação */
    val MODES = listOf(
        Triple("auto", "Chrome do celular", "O padrão: se apresenta como o Chrome do Android"),
        Triple("chromeplus", "Chrome do celular + ajustes", "Igual ao padrão e imita mais detalhes do Chrome nas páginas do Google"),
        Triple("chromepc", "Chrome de computador", "Se apresenta como o Chrome do Windows (o jogo pode abrir na versão de PC)"),
        Triple("safari", "Safari do iPhone", "Se apresenta como o Safari do iPhone"),
        Triple("firefox", "Firefox do celular", "Se apresenta como o Firefox do Android"),
    )

    fun modeName(id: String) = MODES.firstOrNull { it.first == id }?.second ?: MODES[0].second

    /** Página do Google (onde o IdleBox não roda nenhum script). */
    fun isGoogle(url: String?): Boolean {
        val host = try { android.net.Uri.parse(url ?: return false).host ?: return false } catch (_: Exception) { return false }
        return Regex("""(^|\.)(google\.[a-z.]+|gstatic\.com|googleusercontent\.com|withgoogle\.com)$""").containsMatchIn(host)
    }

    /** Tira do user agent o que denuncia o WebView. */
    fun ua(ua: String): String = ua
        .replace("; wv)", ")")
        .replace(Regex("""Version/\d+(\.\d+)* """), "")

    private fun ver(base: String) = Regex("""Chrome/([\d.]+)""").find(base)?.groupValues?.get(1) ?: "131.0.0.0"

    /** Identificação de navegador de cada disfarce. */
    fun loginUA(kind: String, base: String): String {
        val v = ver(base)
        val major = v.substringBefore('.')
        return when (kind) {
            "padrao" -> base
            "firefox" -> "Mozilla/5.0 (Android 14; Mobile; rv:133.0) Gecko/133.0 Firefox/133.0"
            "firefoxpc" -> "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0"
            "edge" -> "${ua(base)} EdgA/$v"
            "edgepc" -> "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36 Edg/$major.0.0.0"
            "chromepc" -> "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
            "safari" -> "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1"
            // o Chrome do Android de verdade esconde o modelo do celular ("K") e a versão miúda
            else -> "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Mobile Safari/537.36"
        }
    }

    /** O objeto window.chrome que o Chrome de verdade tem (só nas páginas do Google, no modo "+ ajustes"). */
    private const val CHROME_SHIM = """(function(){if(window.chrome)return;var n=function(){};
var c={app:{isInstalled:false,InstallState:{DISABLED:'disabled',INSTALLED:'installed',NOT_INSTALLED:'not_installed'},
RunningState:{CANNOT_RUN:'cannot_run',READY_TO_RUN:'ready_to_run',RUNNING:'running'},getDetails:n,getIsInstalled:n,runningState:n},
csi:function(){return{startE:Date.now(),onloadT:Date.now(),pageT:performance.now(),tran:15}},
loadTimes:function(){var t=performance.timing.navigationStart/1000;return{requestTime:t,startLoadTime:t,commitLoadTime:t,
finishDocumentLoadTime:0,finishLoadTime:0,firstPaintTime:0,firstPaintAfterLoadTime:0,navigationType:'Other',wasFetchedViaSpdy:true,
wasNpnNegotiated:true,npnNegotiatedProtocol:'h2',wasAlternateProtocolAvailable:false,connectionInfo:'h2'}}};
try{Object.defineProperty(window,'chrome',{value:c,writable:true,configurable:true,enumerable:true});}catch(e){window.chrome=c;}})();"""

    /** Aplica o disfarce escolhido. Chamar antes de carregar qualquer página. */
    fun apply(wv: WebView, desktop: Boolean, mode: String = Store.settings.googleUA) {
        val s = wv.settings
        val base = WebSettings.getDefaultUserAgent(wv.context)
        s.userAgentString = when {
            desktop && mode == "auto" -> null // fica o de computador que o jogo pediu (aplicado por quem chama)
            else -> loginUA(mode, base)
        } ?: s.userAgentString
        noRequestedWith(s)
        brands(s, base, mode)
        if (mode == "chromeplus" && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                WebViewCompat.addDocumentStartJavaScript(wv, CHROME_SHIM, setOf("https://accounts.google.com", "https://*.google.com"))
            } catch (_: Throwable) {
            }
        }
    }

    /** Pra quem só tem o WebSettings (janelas de atalho). */
    fun apply(s: WebSettings, desktop: Boolean) {
        if (!desktop) s.userAgentString = ua(s.userAgentString)
        noRequestedWith(s)
        brands(s, s.userAgentString, "auto")
    }

    private fun noRequestedWith(s: WebSettings) {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, emptySet())
            }
        } catch (_: Throwable) {
        }
    }

    private fun brands(s: WebSettings, base: String, mode: String) {
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
            val full = ver(base)
            val major = full.substringBefore('.')
            fun brand(name: String, maj: String, fullV: String) =
                UserAgentMetadata.BrandVersion.Builder().setBrand(name).setMajorVersion(maj).setFullVersion(fullV).build()
            val list = listOf(brand("Google Chrome", major, full), brand("Chromium", major, full), brand("Not_A Brand", "24", "24.0.0.0"))
            val b = UserAgentMetadata.Builder(WebSettingsCompat.getUserAgentMetadata(s)).setBrandVersionList(list)
            if (mode == "chromepc") b.setPlatform("Windows").setPlatformVersion("15.0.0").setMobile(false).setModel("")
            else if (mode == "auto" || mode == "chromeplus") b.setModel("")
            WebSettingsCompat.setUserAgentMetadata(s, b.build())
        } catch (_: Throwable) {
        }
    }
}
