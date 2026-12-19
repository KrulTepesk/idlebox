package com.krul.idlebox

import android.webkit.WebSettings
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/**
 * O Google bloqueia o login ("Esse navegador ou app pode não ser seguro") quando percebe que a
 * página está dentro de um app (WebView). Ele percebe por três coisas, e aqui as três ficam iguais
 * às do Chrome do celular:
 *  - a identificação do navegador (user agent) tem "; wv" e "Version/4.0";
 *  - o cabeçalho X-Requested-With manda o nome do app;
 *  - as "client hints" dizem que a marca é "Android WebView".
 */
object Chrome {
    /** Tira do user agent o que denuncia o WebView. */
    fun ua(ua: String): String = ua
        .replace("; wv)", ")")
        .replace(Regex("""Version/\d+(\.\d+)* """), "")

    /** Identificações pra testar no login do Google. */
    fun loginUA(kind: String, base: String): String {
        val chrome = ua(base)
        val ver = Regex("""Chrome/([\d.]+)""").find(base)?.groupValues?.get(1) ?: "131.0.0.0"
        return when (kind) {
            "padrao" -> base
            "firefox" -> "Mozilla/5.0 (Android 14; Mobile; rv:133.0) Gecko/133.0 Firefox/133.0"
            "firefoxpc" -> "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0"
            "edge" -> "$chrome EdgA/$ver"
            "edgepc" -> "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$ver Safari/537.36 Edg/$ver"
            "safari" -> "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1"
            else -> chrome
        }
    }

    fun apply(s: WebSettings, desktop: Boolean) {
        if (!desktop) s.userAgentString = ua(s.userAgentString)
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, emptySet())
            }
        } catch (_: Throwable) {
        }
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                val full = Regex("""Chrome/([\d.]+)""").find(s.userAgentString)?.groupValues?.get(1) ?: "131.0.0.0"
                val major = full.substringBefore('.')
                fun brand(name: String, maj: String, fullV: String) =
                    UserAgentMetadata.BrandVersion.Builder().setBrand(name).setMajorVersion(maj).setFullVersion(fullV).build()
                val brands = listOf(
                    brand("Google Chrome", major, full),
                    brand("Chromium", major, full),
                    brand("Not_A Brand", "24", "24.0.0.0"),
                )
                val cur = WebSettingsCompat.getUserAgentMetadata(s)
                WebSettingsCompat.setUserAgentMetadata(s, UserAgentMetadata.Builder(cur).setBrandVersionList(brands).build())
            }
        } catch (_: Throwable) {
        }
    }
}
