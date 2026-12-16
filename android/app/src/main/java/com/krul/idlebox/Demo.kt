package com.krul.idlebox

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Só no APK de teste (debuggable): monta contas de exemplo e abre telas pelo comando
 * `am start --ez demo true --es tema neon --es abrir config`. Usado pelo teste no emulador.
 */
object Demo {
    fun seedIfAsked(ctx: Context, intent: Intent?) {
        if (intent?.getBooleanExtra("demo", false) != true) return
        val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (_: Exception) { "" }
        fun game(id: String, name: String, url: String, desktop: Boolean, triggers: String = "", fields: JSONArray = JSONArray()) =
            JSONObject().put("id", id).put("name", name).put("url", url).put("desktop", desktop).put("dropWords", "")
                .put("triggers", triggers).put("links", JSONArray()).put("fields", fields)
        fun acc(id: String, g: String, name: String, on: Boolean) =
            JSONObject().put("id", id).put("gameId", g).put("name", name).put("autostart", on).put("history", JSONArray())
        val o = JSONObject()
            .put("games", JSONArray()
                .put(game("gteste", "Reino de Teste", "file:///android_asset/teste.html", false, "inventário cheio",
                    JSONArray().put(JSONObject().put("name", "Ouro").put("sel", "#ouro"))))
                .put(game("gkit", "Kittens Game", "https://kittensgame.com/web/", true))
                .put(game("gcookie", "Cookie Clicker", "https://orteil.dashnet.org/cookieclicker/", true)))
            .put("accounts", JSONArray()
                .put(acc("cteste", "gteste", "Principal", true))
                .put(acc("ck1", "gkit", "Kittens 1", true))
                .put(acc("cck", "gcookie", "Cookie 1", true))
                .put(acc("ck2", "gkit", "Kittens 2", false)))
            .put("schedule", JSONArray()
                .put(JSONObject().put("id", "r1").put("hora", "08:00").put("dias", JSONArray(listOf(1, 2, 3, 4, 5))).put("acao", "ligar").put("alvo", "todas").put("on", true))
                .put(JSONObject().put("id", "r2").put("hora", "23:30").put("dias", JSONArray(listOf(0, 1, 2, 3, 4, 5, 6))).put("acao", "desligar").put("alvo", "ck2").put("on", true)))
            .put("presets", JSONArray()
                .put(JSONObject().put("id", "p1").put("name", "Farm noturno").put("on", JSONArray(listOf("cteste", "ck1"))).put("view", "grid")))
            .put("settings", JSONObject().put("view", "tabs").put("selected", "cteste").put("eco", false).put("watchSec", 10)
                .put("lastSeenVersion", ver).put("notifiedVersion", ver).put("theme", "neon").put("lang", "pt"))
        File(ctx.filesDir, "config.json").writeText(o.toString())
        File(ctx.filesDir, "cofre.json").delete()
    }

    fun applyExtras(intent: Intent?) {
        intent ?: return
        val s = Store.settings
        intent.getStringExtra("tema")?.let { s.theme = it }
        intent.getStringExtra("view")?.let { s.view = it }
        intent.getStringExtra("lang")?.let { s.lang = it }
        Store.writeNow()
    }

    fun preview(act: MainActivity, intent: Intent?) {
        val what = intent?.getStringExtra("abrir") ?: return
        val wait = intent.getLongExtra("espera", 1500L)
        act.handler.postDelayed({
            val a = Store.acc("cteste")
            when (what) {
                "config" -> act.openSettings()
                "temas" -> act.openThemes()
                "agenda" -> act.openSchedule()
                "arranjos" -> act.openPresets()
                "dados" -> a?.let { act.showGameData(it) }
                "menu" -> a?.let { act.accountMenu(it) }
                "resumo" -> { act.summaryOpen = true; act.renderAll() }
                "flutuante" -> a?.let { act.enterFloating(it) }
                "escolher" -> a?.let { act.pickField(it, "XP") }
                "editar" -> Store.game("gteste")?.let { act.editGame(it) }
                "novidades" -> act.showChangelog(null)
                "cofre" -> a?.let { acc ->
                    Cofre.set(acc.id, "krul", "senha-de-teste")
                    act.tiles[acc.id]?.let { t -> act.fillLogin(t, submit = false, auto = false) }
                }
            }
        }, wait)
    }
}
