package com.krul.idlebox

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// só textos da página de erro do navegador: frases como "desconectado" podem aparecer no chat do jogo
const val DEFAULT_DROP_WORDS = "webpage not available, página da web não disponível, " +
    "err_internet_disconnected, err_connection_, err_name_not_resolved, err_network_changed, err_timed_out"

class Link(var name: String, var url: String)

class Game(
    val id: String,
    var name: String,
    var url: String,
    /** abre como site de computador (a maioria dos idle só funciona assim) */
    var desktop: Boolean = true,
    var dropWords: String = "",
    var links: MutableList<Link> = mutableListOf(),
)

class HistoryItem(val t: String, val d: String, val text: String, val kind: String)

class Account(
    val id: String,
    var gameId: String,
    var name: String,
    var autostart: Boolean = false,
    var lastUrl: String? = null,
    var restartHours: Int = 0,
    var history: MutableList<HistoryItem> = mutableListOf(),
    var dayD: String = "",
    var dayMs: Long = 0,
    var dayOpt: Int = 0,
    var dayDrops: Int = 0,
) {
    /** zera as estatísticas na virada do dia */
    fun day(): Account {
        val t = today()
        if (dayD != t) { dayD = t; dayMs = 0; dayOpt = 0; dayDrops = 0 }
        return this
    }
}

class Settings {
    var view = "tabs"            // tabs | grid
    var selected: String? = null
    var muteAll = false
    var eco = true
    var blockAds = true
    var keepAwake = false
    var watch = true
    var watchSec = 30
    var dropWords = DEFAULT_DROP_WORDS
    var lowMemMb = 400
    var alertNotify = true
    var alertEachDrop = false
    var discord = ""
    var tgToken = ""
    var tgChat = ""
    var lastSeenVersion = ""
    var notifiedVersion = ""
}

fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
fun hhmm(): String = SimpleDateFormat("HH:mm", Locale.US).format(Date())
fun uid(p: String): String = p + java.lang.Long.toString((Math.random() * 1e12).toLong(), 36).take(6)

object Store {
    val games = mutableListOf<Game>()
    val accounts = mutableListOf<Account>()
    var settings = Settings()
    private lateinit var file: File
    private val handler = Handler(Looper.getMainLooper())
    private val saveRunnable = Runnable { writeNow() }

    fun game(id: String) = games.firstOrNull { it.id == id }
    fun acc(id: String) = accounts.firstOrNull { it.id == id }

    fun load(ctx: Context) {
        file = File(ctx.filesDir, "config.json")
        games.clear(); accounts.clear(); settings = Settings()
        if (!file.exists()) return
        try {
            val o = JSONObject(file.readText())
            o.optJSONArray("games")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val g = arr.getJSONObject(i)
                    val links = mutableListOf<Link>()
                    g.optJSONArray("links")?.let { la ->
                        for (j in 0 until la.length()) la.getJSONObject(j).let { links.add(Link(it.optString("name"), it.optString("url"))) }
                    }
                    games.add(Game(g.getString("id"), g.optString("name"), g.optString("url"), g.optBoolean("desktop", true), g.optString("dropWords"), links))
                }
            }
            o.optJSONArray("accounts")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val a = arr.getJSONObject(i)
                    val hist = mutableListOf<HistoryItem>()
                    a.optJSONArray("history")?.let { ha ->
                        for (j in 0 until ha.length()) ha.getJSONObject(j).let { hist.add(HistoryItem(it.optString("t"), it.optString("d"), it.optString("text"), it.optString("kind"))) }
                    }
                    accounts.add(Account(
                        a.getString("id"), a.optString("gameId"), a.optString("name"), a.optBoolean("autostart"),
                        if (a.isNull("lastUrl")) null else a.optString("lastUrl"), a.optInt("restartHours"), hist,
                        a.optString("dayD"), a.optLong("dayMs"), a.optInt("dayOpt"), a.optInt("dayDrops"),
                    ))
                }
            }
            o.optJSONObject("settings")?.let { s ->
                settings.view = s.optString("view", "tabs")
                settings.selected = if (s.isNull("selected")) null else s.optString("selected", "").ifEmpty { null }
                settings.muteAll = s.optBoolean("muteAll")
                settings.eco = s.optBoolean("eco", true)
                settings.blockAds = s.optBoolean("blockAds", true)
                settings.keepAwake = s.optBoolean("keepAwake")
                settings.watch = s.optBoolean("watch", true)
                settings.watchSec = s.optInt("watchSec", 30)
                settings.dropWords = s.optString("dropWords", DEFAULT_DROP_WORDS)
                settings.lowMemMb = s.optInt("lowMemMb", 400)
                settings.alertNotify = s.optBoolean("alertNotify", true)
                settings.alertEachDrop = s.optBoolean("alertEachDrop")
                settings.discord = s.optString("discord")
                settings.tgToken = s.optString("tgToken")
                settings.tgChat = s.optString("tgChat")
                settings.lastSeenVersion = s.optString("lastSeenVersion")
                settings.notifiedVersion = s.optString("notifiedVersion")
            }
        } catch (_: Exception) {
            // arquivo corrompido: começa do zero
        }
    }

    fun save() {
        handler.removeCallbacks(saveRunnable)
        handler.postDelayed(saveRunnable, 500)
    }

    fun writeNow() {
        handler.removeCallbacks(saveRunnable)
        val o = JSONObject()
        o.put("games", JSONArray().apply {
            games.forEach { g ->
                put(JSONObject().apply {
                    put("id", g.id); put("name", g.name); put("url", g.url); put("desktop", g.desktop); put("dropWords", g.dropWords)
                    put("links", JSONArray().apply { g.links.forEach { l -> put(JSONObject().put("name", l.name).put("url", l.url)) } })
                })
            }
        })
        o.put("accounts", JSONArray().apply {
            accounts.forEach { a ->
                put(JSONObject().apply {
                    put("id", a.id); put("gameId", a.gameId); put("name", a.name); put("autostart", a.autostart)
                    put("lastUrl", a.lastUrl ?: JSONObject.NULL); put("restartHours", a.restartHours)
                    put("dayD", a.dayD); put("dayMs", a.dayMs); put("dayOpt", a.dayOpt); put("dayDrops", a.dayDrops)
                    put("history", JSONArray().apply {
                        a.history.take(60).forEach { h -> put(JSONObject().put("t", h.t).put("d", h.d).put("text", h.text).put("kind", h.kind)) }
                    })
                })
            }
        })
        val s = settings
        o.put("settings", JSONObject().apply {
            put("view", s.view); put("selected", s.selected ?: JSONObject.NULL); put("muteAll", s.muteAll); put("eco", s.eco)
            put("blockAds", s.blockAds); put("keepAwake", s.keepAwake); put("watch", s.watch); put("watchSec", s.watchSec)
            put("dropWords", s.dropWords); put("lowMemMb", s.lowMemMb); put("alertNotify", s.alertNotify)
            put("alertEachDrop", s.alertEachDrop); put("discord", s.discord); put("tgToken", s.tgToken); put("tgChat", s.tgChat)
            put("lastSeenVersion", s.lastSeenVersion); put("notifiedVersion", s.notifiedVersion)
        })
        try {
            val tmp = File(file.parentFile, "config.json.tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(file)
        } catch (_: Exception) { }
    }

    fun log(a: Account, text: String, kind: String = "") {
        a.history.add(0, HistoryItem(hhmm(), today(), text, kind))
        while (a.history.size > 60) a.history.removeAt(a.history.size - 1)
        save()
    }
}
