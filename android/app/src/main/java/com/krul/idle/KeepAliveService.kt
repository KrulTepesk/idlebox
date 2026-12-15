package com.krul.idle

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Serviço em primeiro plano: mantém o app vivo (e as contas rodando) com a tela
 * desligada ou com o app em segundo plano. Mostra quantas contas estão ligadas.
 */
class KeepAliveService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // reiniciado pelo sistema sem o app aberto: não há contas, então não fica de enfeite
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val text = intent.getStringExtra(EXTRA_TEXT) ?: "Contas rodando"
        val n = build(this, text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
        setWake(intent.getBooleanExtra(EXTRA_WAKE, false))
        return START_NOT_STICKY
    }

    private fun setWake(on: Boolean) {
        if (on && wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KrulIdle:contas").apply {
                setReferenceCounted(false)
                acquire()
            }
        } else if (!on) {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        }
    }

    override fun onDestroy() {
        setWake(false)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_RUN = "rodando"
        const val CHANNEL_ALERT = "alertas"
        const val NOTIF_ID = 1
        const val EXTRA_TEXT = "text"
        const val EXTRA_WAKE = "wake"

        fun channels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_RUN, "Contas rodando", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Aviso fixo enquanto há contas ligadas"
                setShowBadge(false)
            })
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ALERT, "Alertas de queda", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Quando uma conta cai ou precisa de você"
            })
        }

        fun build(ctx: Context, text: String): Notification {
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return Notification.Builder(ctx, CHANNEL_RUN)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Krul Idle")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setColor(C.ACCENT)
                .build()
        }

        fun update(ctx: Context, running: Int, wake: Boolean) {
            val i = Intent(ctx, KeepAliveService::class.java)
            if (running == 0) {
                ctx.stopService(i)
                return
            }
            i.putExtra(EXTRA_TEXT, if (running == 1) "1 conta rodando" else "$running contas rodando")
            i.putExtra(EXTRA_WAKE, wake)
            try {
                ctx.startForegroundService(i)
            } catch (_: Exception) {
                // Android pode recusar iniciar em segundo plano; tenta de novo quando o app voltar
            }
        }
    }
}
