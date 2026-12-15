package com.krul.idlebox

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Alertas: notificação do Android, webhook do Discord e bot do Telegram. */
object Alerts {
    private var nextId = 100

    /** Retorna uma mensagem de erro de configuração, ou null se está tudo certo. */
    fun validate(discord: String, tgToken: String): String? {
        val d = discord.trim()
        if (d.isNotEmpty() && !(d.startsWith("https://discord.com/api/webhooks/") || d.startsWith("https://discordapp.com/api/webhooks/")))
            return "O link do Discord precisa ser um webhook (https://discord.com/api/webhooks/...)"
        val t = tgToken.trim()
        if (t.isNotEmpty() && !t.all { it.isLetterOrDigit() || it == ':' || it == '_' || it == '-' })
            return "Token do Telegram inválido"
        return null
    }

    fun send(
        ctx: Context, title: String, body: String,
        notify: Boolean = Store.settings.alertNotify,
        discord: String = Store.settings.discord,
        tgToken: String = Store.settings.tgToken,
        tgChat: String = Store.settings.tgChat,
    ) {
        if (notify) notifyLocal(ctx, title, body)
        if (validate(discord, tgToken) != null) return
        val d = discord.trim(); val t = tgToken.trim(); val c = tgChat.trim()
        thread(isDaemon = true) {
            if (d.isNotEmpty()) post(d, JSONObject().put("username", "IdleBox").put("content", "**$title**\n$body"))
            if (t.isNotEmpty() && c.isNotEmpty()) post("https://api.telegram.org/bot$t/sendMessage", JSONObject().put("chat_id", c).put("text", "$title\n$body"))
        }
    }

    private fun notifyLocal(ctx: Context, title: String, body: String) {
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(ctx, KeepAliveService.CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setColor(C.ACCENT)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(nextId++, n)
    }

    private fun post(url: String, json: JSONObject) {
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(json.toString().toByteArray(Charsets.UTF_8)) }
            conn.responseCode
            conn.disconnect()
        } catch (_: Exception) { }
    }
}
