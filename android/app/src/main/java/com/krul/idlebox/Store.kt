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

/** Um número da tela do jogo que o app acompanha (ouro, nível, XP…). */
class Campo(var name: String, var sel: String)

/** Regra do agendador: em [hora] nos [dias] (0 = domingo), faz [acao] em [alvo] ("todas" ou id da conta). */
class Regra(val id: String, var hora: String, var dias: MutableSet<Int>, var acao: String, var alvo: String, var on: Boolean = true)

/** Arranjo: quais contas ficam ligadas + jeito de mostrar (abas/grade). */
class Arranjo(val id: String, var name: String, var on: List<String>, var view: String)

class Game(
    val id: String,
    var name: String,
    var url: String,
    /** abre como site de computador (a maioria dos idle só funciona assim) */
    var desktop: Boolean = true,
    var dropWords: String = "",
    var links: MutableList<Link> = mutableListOf(),
    /** textos que geram alerta quando aparecem na tela (um por linha) */
    var triggers: String = "",
    var fields: MutableList<Campo> = mutableListOf(),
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
    /** preenche o login sozinho (cofre) quando o jogo deslogar */
    var autoLogin: Boolean = false,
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
    var theme = "neon"
    var lang = "auto"
    var alertShot = true
    /** disfarce do navegador pro login do Google (Chrome.MODES) */
    var googleUA = "auto"
}

fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
fun hhmm(): String = SimpleDateFormat("HH:mm", Locale.US).format(Date())
fun uid(p: String): String = p + java.lang.Long.toString((Math.random() * 1e12).toLong(), 36).take(6)

object Store {
    val games = mutableListOf<Game>()
    val accounts = mutableListOf<Account>()
    var settings = Settings()
    val schedule = mutableListOf<Regra>()
    val presets = mutableListOf<Arranjo>()
    private lateinit var file: File
    private val handler = Handler(Looper.getMainLooper())
    private val saveRunnable = Runnable { writeNow() }

    fun game(id: String) = games.firstOrNull { it.id == id }
    fun acc(id: String) = accounts.firstOrNull { it.id == id }

    fun load(ctx: Context) {
        file = File(ctx.filesDir, "config.json")
        games.clear(); accounts.clear(); schedule.clear(); presets.clear(); settings = Settings()
        if (!file.exists()) return
        try {
            fromJson(JSONObject(file.readText()), withSettings = true)
        } catch (_: Exception) {
            // arquivo corrompido: guarda uma cópia e começa do zero
            try { file.copyTo(File(file.parentFile, "config.estragado.json"), overwrite = true) } catch (_: Exception) { }
        }
    }

    private fun JSONObject.str(k: String, def: String = ""): String = if (isNull(k)) def else optString(k, def)

    /** Lê jogos, contas e (opcional) ajustes. Aceita também o arquivo exportado pela versão de PC. */
    fun fromJson(o: JSONObject, withSettings: Boolean) {
        games.clear(); accounts.clear(); schedule.clear(); presets.clear()
        o.optJSONArray("games")?.let { arr ->
            for (i in 0 until arr.length()) {
                val g = arr.getJSONObject(i)
                val links = mutableListOf<Link>()
                g.optJSONArray("links")?.let { la ->
                    for (j in 0 until la.length()) la.getJSONObject(j).let { links.add(Link(it.optString("name"), it.optString("url"))) }
                }
                val fields = mutableListOf<Campo>()
                g.optJSONArray("fields")?.let { fa ->
                    for (j in 0 until fa.length()) fa.getJSONObject(j).let { fields.add(Campo(it.optString("name"), it.optString("sel"))) }
                }
                games.add(Game(g.getString("id"), g.str("name"), g.str("url"), g.optBoolean("desktop", true), g.str("dropWords"), links, g.str("triggers"), fields))
            }
        }
        o.optJSONArray("accounts")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                val id = a.optString("id")
                if (!Regex("^[A-Za-z0-9_-]{1,40}$").matches(id)) continue
                val hist = mutableListOf<HistoryItem>()
                a.optJSONArray("history")?.let { ha ->
                    for (j in 0 until ha.length()) ha.getJSONObject(j).let { hist.add(HistoryItem(it.optString("t"), it.optString("d"), it.optString("text"), it.optString("kind"))) }
                }
                accounts.add(Account(
                    id, a.str("gameId"), a.str("name"), a.optBoolean("autostart"),
                    if (a.isNull("lastUrl")) null else a.optString("lastUrl").ifEmpty { null }, a.optInt("restartHours"), hist,
                    a.str("dayD"), a.optLong("dayMs"), a.optInt("dayOpt"), a.optInt("dayDrops"), a.optBoolean("autoLogin"),
                ))
            }
        }
        o.optJSONArray("schedule")?.let { arr ->
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                val dias = mutableSetOf<Int>()
                r.optJSONArray("dias")?.let { da -> for (j in 0 until da.length()) dias.add(da.getInt(j)) }
                schedule.add(Regra(r.optString("id", uid("r")), r.optString("hora"), dias, r.optString("acao"), r.optString("alvo", "todas"), r.optBoolean("on", true)))
            }
        }
        o.optJSONArray("presets")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                val on = mutableListOf<String>()
                p.optJSONArray("on")?.let { oa -> for (j in 0 until oa.length()) on.add(oa.getString(j)) }
                presets.add(Arranjo(p.optString("id", uid("p")), p.optString("name"), on, p.optString("view", "grid")))
            }
        }
        if (!withSettings) return
        o.optJSONObject("settings")?.let { s ->
            settings.view = s.optString("view", "tabs")
            settings.selected = if (s.isNull("selected")) null else s.optString("selected", "").ifEmpty { null }
            settings.muteAll = s.optBoolean("muteAll")
            settings.eco = s.optBoolean("eco", true)
            settings.blockAds = s.optBoolean("blockAds", true)
            settings.googleUA = s.optString("googleUA", "auto")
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
            settings.theme = s.optString("theme", "neon")
            settings.lang = s.optString("lang", "auto")
            settings.alertShot = s.optBoolean("alertShot", true)
        }
    }

    fun save() {
        handler.removeCallbacks(saveRunnable)
        handler.postDelayed(saveRunnable, 500)
    }

    fun toJson(withSecrets: Boolean = true): JSONObject {
        val o = JSONObject()
        o.put("games", JSONArray().apply {
            games.forEach { g ->
                put(JSONObject().apply {
                    put("id", g.id); put("name", g.name); put("url", g.url); put("desktop", g.desktop); put("dropWords", g.dropWords)
                    put("triggers", g.triggers)
                    put("links", JSONArray().apply { g.links.forEach { l -> put(JSONObject().put("name", l.name).put("url", l.url)) } })
                    put("fields", JSONArray().apply { g.fields.forEach { f -> put(JSONObject().put("name", f.name).put("sel", f.sel)) } })
                })
            }
        })
        o.put("accounts", JSONArray().apply {
            accounts.forEach { a ->
                put(JSONObject().apply {
                    put("id", a.id); put("gameId", a.gameId); put("name", a.name); put("autostart", a.autostart)
                    put("lastUrl", a.lastUrl ?: JSONObject.NULL); put("restartHours", a.restartHours)
                    put("dayD", a.dayD); put("dayMs", a.dayMs); put("dayOpt", a.dayOpt); put("dayDrops", a.dayDrops)
                    put("autoLogin", a.autoLogin)
                    put("history", JSONArray().apply {
                        a.history.take(60).forEach { h -> put(JSONObject().put("t", h.t).put("d", h.d).put("text", h.text).put("kind", h.kind)) }
                    })
                })
            }
        })
        o.put("schedule", JSONArray().apply {
            schedule.forEach { r ->
                put(JSONObject().put("id", r.id).put("hora", r.hora).put("dias", JSONArray(r.dias.sorted()))
                    .put("acao", r.acao).put("alvo", r.alvo).put("on", r.on))
            }
        })
        o.put("presets", JSONArray().apply {
            presets.forEach { p -> put(JSONObject().put("id", p.id).put("name", p.name).put("on", JSONArray(p.on)).put("view", p.view)) }
        })
        val s = settings
        o.put("settings", JSONObject().apply {
            put("view", s.view); put("selected", s.selected ?: JSONObject.NULL); put("muteAll", s.muteAll); put("eco", s.eco)
            put("googleUA", s.googleUA); put("blockAds", s.blockAds); put("keepAwake", s.keepAwake); put("watch", s.watch); put("watchSec", s.watchSec)
            put("dropWords", s.dropWords); put("lowMemMb", s.lowMemMb); put("alertNotify", s.alertNotify)
            put("alertEachDrop", s.alertEachDrop)
            put("discord", if (withSecrets) s.discord else ""); put("tgToken", if (withSecrets) s.tgToken else ""); put("tgChat", if (withSecrets) s.tgChat else "")
            put("lastSeenVersion", s.lastSeenVersion); put("notifiedVersion", s.notifiedVersion)
            put("theme", s.theme); put("lang", s.lang); put("alertShot", s.alertShot)
        })
        return o
    }

    fun writeNow() {
        handler.removeCallbacks(saveRunnable)
        if (!::file.isInitialized) return
        try {
            val tmp = File(file.parentFile, "config.json.tmp")
            tmp.writeText(toJson().toString())
            tmp.renameTo(file)
        } catch (_: Exception) { }
    }

    fun log(a: Account, text: String, kind: String = "") {
        a.history.add(0, HistoryItem(hhmm(), today(), text, kind))
        while (a.history.size > 60) a.history.removeAt(a.history.size - 1)
        save()
    }
}
