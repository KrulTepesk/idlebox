package com.krul.idlebox

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import org.json.JSONArray

/** Novidades de cada versão (changelog/changelog.json do repositório, embutido no APK). */
object Changelog {
    class Item(val tipo: String, val onde: String, val texto: String)
    class Versao(val versao: String, val data: String, val titulo: String, val itens: List<Item>)

    fun load(ctx: Context): List<Versao> = try {
        val arr = JSONArray(ctx.assets.open("changelog.json").bufferedReader(Charsets.UTF_8).use { it.readText() })
        (0 until arr.length()).map { i ->
            val v = arr.getJSONObject(i)
            val itens = v.optJSONArray("itens") ?: JSONArray()
            Versao(
                v.optString("versao"), v.optString("data"), v.optString("titulo"),
                (0 until itens.length()).map { j -> itens.getJSONObject(j).let { Item(it.optString("tipo"), it.optString("onde"), it.optString("texto")) } },
            )
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun verNum(v: String): Long = v.split(".").fold(0L) { acc, p -> acc * 1000 + (p.filter { it.isDigit() }.toLongOrNull() ?: 0L) }

    private fun tag(tipo: String): Pair<String, Int> = when (tipo) {
        "novo" -> "Novo" to Color.parseColor("#86EFAC")
        "melhoria" -> "Melhoria" to Color.parseColor("#C4B5FD")
        "correcao" -> "Correção" to Color.parseColor("#FDBA74")
        "aviso" -> "Atenção" to Color.parseColor("#FCA5A5")
        else -> tipo to C.TEXT2
    }

    /** Texto formatado; versões mais novas que [since] ganham destaque. */
    fun render(list: List<Versao>, since: String?, current: String): CharSequence {
        val sb = SpannableStringBuilder()
        fun span(text: String, vararg spans: Any) {
            val start = sb.length
            sb.append(text)
            spans.forEach { sb.setSpan(it, start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        }
        list.forEachIndexed { idx, v ->
            if (idx > 0) sb.append("\n\n")
            val isNew = since != null && verNum(v.versao) > verNum(since)
            span(" v${v.versao} ", StyleSpan(Typeface.BOLD), ForegroundColorSpan(if (isNew) C.ON_ACCENT else C.TEXT),
                BackgroundColorSpan(if (isNew) C.ACCENT else C.SURFACE3))
            sb.append("  ")
            span(v.titulo, StyleSpan(Typeface.BOLD), ForegroundColorSpan(C.TEXT), RelativeSizeSpan(1.08f))
            if (v.versao == current) span("  · sua versão", ForegroundColorSpan(C.OK), RelativeSizeSpan(0.85f))
            sb.append("\n")
            span(v.data.split("-").reversed().joinToString("/"), ForegroundColorSpan(C.MUTED), RelativeSizeSpan(0.85f))
            v.itens.forEach { i ->
                sb.append("\n\n")
                val (label, color) = tag(i.tipo)
                span(label, StyleSpan(Typeface.BOLD), ForegroundColorSpan(color), RelativeSizeSpan(0.85f))
                if (i.onde == "pc" || i.onde == "android") {
                    span(if (i.onde == "pc") "  · PC" else "  · Android", ForegroundColorSpan(C.MUTED), RelativeSizeSpan(0.85f))
                }
                sb.append("\n")
                span(i.texto, ForegroundColorSpan(C.TEXT2))
            }
        }
        return sb
    }
}
