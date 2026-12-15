package com.krul.idle

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Atualização automática pelo GitHub (mesmo esquema da versão de PC):
 * lê o versao.json do repositório, baixa o APK novo, confere o SHA-256 e
 * pede pro Android instalar (o sistema mostra a tela de confirmação).
 */
object Updater {
    private const val MANIFEST_URL = "https://raw.githubusercontent.com/KrulTepesk/krul-idle/main/versao.json"
    private const val ALLOWED_PREFIX = "https://github.com/KrulTepesk/krul-idle/releases/download/"
    private val main = Handler(Looper.getMainLooper())

    class Info(val latest: String, val versionCode: Long, val notes: String, val url: String, val sha256: String, val available: Boolean)

    fun currentCode(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }

    fun currentName(ctx: Context): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    private fun get(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15000
        conn.readTimeout = 60000
        conn.setRequestProperty("User-Agent", "KrulIdle-Android")
        try {
            // o GitHub redireciona os downloads de release pra outro domínio (https -> https)
            var c = conn
            var hops = 0
            while (c.responseCode in 300..399 && hops < 5) {
                val loc = c.getHeaderField("Location") ?: break
                c.disconnect()
                c = URL(URL(c.url, loc).toString()).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 60000
                c.setRequestProperty("User-Agent", "KrulIdle-Android")
                hops++
            }
            if (c.responseCode != 200) throw Exception("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    /** Procura atualização em segundo plano. cb roda na thread principal (null = erro). */
    fun check(ctx: Context, cb: (Info?, String?) -> Unit) {
        val app = ctx.applicationContext
        thread(isDaemon = true) {
            try {
                val json = JSONObject(String(get("$MANIFEST_URL?t=${System.currentTimeMillis() / 1000}"), Charsets.UTF_8))
                val a = json.optJSONObject("android") ?: throw Exception("essa versão não tem APK")
                val code = a.optLong("versionCode", 0)
                val info = Info(
                    json.optString("versao"), code, json.optString("novidades"),
                    a.optString("url"), a.optString("sha256"), code > currentCode(app),
                )
                main.post { cb(info, null) }
            } catch (e: Exception) {
                main.post { cb(null, "sem conexão com o GitHub (${e.message})") }
            }
        }
    }

    /** Pode instalar APK? (Android 8+: a pessoa precisa liberar "instalar apps desconhecidos" pro Krul Idle.) */
    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
    }

    /** Baixa, confere e manda instalar. onError roda na thread principal. */
    fun install(ctx: Context, info: Info, onError: (String) -> Unit) {
        val app = ctx.applicationContext
        if (!info.url.startsWith(ALLOWED_PREFIX)) return onError("endereço de download fora do repositório oficial")
        thread(isDaemon = true) {
            try {
                val bytes = get(info.url)
                val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                if (!hash.equals(info.sha256.trim(), ignoreCase = true)) throw Exception("o arquivo baixado não confere (SHA-256 diferente)")
                val file = File(app.cacheDir, "atualizacao.apk")
                file.writeBytes(bytes)

                val pi = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                val sid = pi.createSession(params)
                pi.openSession(sid).use { s ->
                    s.openWrite("krul-idle.apk", 0, file.length()).use { out ->
                        file.inputStream().use { it.copyTo(out) }
                        s.fsync(out)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val pending = PendingIntent.getBroadcast(app, sid, Intent(app, UpdateReceiver::class.java), flags)
                    s.commit(pending.intentSender)
                }
                file.delete()
            } catch (e: Exception) {
                main.post { onError(e.message ?: "erro desconhecido") }
            }
        }
    }
}

/** Recebe a resposta do instalador do Android e abre a tela de confirmação. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirm?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { context.startActivity(it) } catch (_: Exception) { }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> { /* o Android reabre o app atualizado */ }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "instalação cancelada"
                Toast.makeText(context, "Atualização não instalada: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}
