package com.krul.idlebox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.view.View
import android.webkit.WebView
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.text.NumberFormat
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.abs
import kotlin.math.max

// ============================================================ números lidos da tela

object Numeros {
    private val numRe = Regex("""-?\d[\d.,]*\s*(mil|mi|bi|k|m|b|t)?\b""", RegexOption.IGNORE_CASE)
    private val milhar = Regex("""^-?\d{1,3}([.,]\d{3})+$""")

    /** Entende "1.234.567", "1,234,567", "12,5k", "3.2M", "1 234", "Ouro: 15.300". */
    fun parse(txt: String?): Double? {
        if (txt.isNullOrBlank()) return null
        val clean = txt.replace(Regex("""(\d)[\s ](?=\d{3}\b)"""), "$1")
        val m = numRe.find(clean) ?: return null
        var s = m.value.replace(Regex("""[^\d.,-]"""), "")
        s = when {
            milhar.matches(s) -> s.replace(".", "").replace(",", "")
            s.contains('.') && s.contains(',') ->
                if (s.lastIndexOf(',') > s.lastIndexOf('.')) s.replace(".", "").replace(',', '.') else s.replace(",", "")
            else -> s.replace(',', '.')
        }
        val v = s.toDoubleOrNull() ?: return null
        val mult = when (m.groupValues[1].lowercase()) {
            "k", "mil" -> 1e3; "m", "mi" -> 1e6; "b", "bi" -> 1e9; "t" -> 1e12; else -> 1.0
        }
        return v * mult
    }

    /** Ganho por hora: soma só as subidas da última hora (gastar ouro ou zerar XP não vira "prejuízo"). */
    fun perHour(hist: List<Pair<Long, Double>>, now: Long = System.currentTimeMillis()): Double? {
        val h = hist.filter { now - it.first <= 3_600_000L }
        if (h.size < 2) return null
        val hours = (h.last().first - h.first().first) / 3_600_000.0
        if (hours < 2.0 / 60) return null
        var up = 0.0
        for (i in 1 until h.size) up += max(0.0, h[i].second - h[i - 1].second)
        return up / hours
    }

    fun fmt(v: Double?): String {
        if (v == null) return "—"
        val a = abs(v)
        val loc = Locale("pt", "BR")
        return when {
            a >= 1e12 -> String.format(loc, "%.1f tri", v / 1e12)
            a >= 1e9 -> String.format(loc, "%.1f bi", v / 1e9)
            a >= 1e6 -> String.format(loc, "%.1f mi", v / 1e6)
            a >= 1e4 -> String.format(loc, "%.1f mil", v / 1e3)
            else -> NumberFormat.getNumberInstance(loc).apply { maximumFractionDigits = 1 }.format(v)
        }
    }
}

/** Valores de um dado de uma conta (só na memória, como no PC). */
class Valor {
    var text = ""
    var v: Double? = null
    val hist: MutableList<Pair<Long, Double>> = mutableListOf()
}

// ============================================================ cofre de logins (Android Keystore)

/** Usuário e senha criptografados com uma chave que só existe neste aparelho (Android Keystore). */
object Cofre {
    private const val ALIAS = "idlebox-cofre"
    private lateinit var file: File
    private val data = JSONObject()

    fun load(ctx: Context) {
        file = File(ctx.filesDir, "cofre.json")
        try {
            if (file.exists()) {
                val o = JSONObject(file.readText())
                o.keys().forEach { data.put(it, o.getJSONObject(it)) }
            }
        } catch (_: Exception) { }
    }

    fun has(id: String) = data.has(id)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    private fun enc(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(s.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun dec(s: String): String {
        val all = Base64.decode(s, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
        return String(c.doFinal(all, 12, all.size - 12), Charsets.UTF_8)
    }

    fun set(id: String, user: String, pass: String) {
        data.put(id, JSONObject().put("u", enc(user)).put("p", enc(pass)))
        write()
    }

    fun delete(id: String) {
        if (data.remove(id) != null) write()
    }

    /** (usuário, senha) ou null. */
    fun get(id: String): Pair<String, String>? = try {
        data.optJSONObject(id)?.let { dec(it.getString("u")) to dec(it.getString("p")) }
    } catch (_: Exception) { null }

    private fun write() {
        try {
            val tmp = File(file.parentFile, "cofre.json.tmp")
            tmp.writeText(data.toString())
            tmp.renameTo(file)
        } catch (_: Exception) { }
    }
}

/** JS que preenche usuário/senha na página (só no site do jogo). Volta "ok", "nopw", "host" ou "erro". */
fun fillJs(user: String, pass: String, host: String, submit: Boolean): String {
    val q = { s: String -> JSONObject.quote(s) }
    return "(function(u,p,host,submit){try{" +
        "if(host&&!(location.hostname===host||location.hostname.endsWith('.'+host)))return 'host';" +
        "var vis=function(e){return e&&e.offsetParent!==null&&!e.disabled&&!e.readOnly};" +
        "var pw=[].slice.call(document.querySelectorAll('input[type=password]')).find(vis);if(!pw)return 'nopw';" +
        "var root=pw.form||document;" +
        "var c=[].slice.call(root.querySelectorAll('input[type=email],input[type=text],input[type=tel],input:not([type])')).filter(vis);" +
        "var user=null;for(var i=0;i<c.length;i++){if(c[i].compareDocumentPosition(pw)&4)user=c[i];}user=user||c[0];" +
        "var set=function(el,val){var d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');d.set.call(el,val);" +
        "el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));};" +
        "if(user&&u)set(user,u);set(pw,p);" +
        "if(submit){var f=pw.form;var b=f&&(f.querySelector('button[type=submit],input[type=submit]')||f.querySelector('button'));" +
        "if(b)b.click();else if(f&&f.requestSubmit)f.requestSubmit();}" +
        "return 'ok';}catch(e){return 'erro'}})(${q(user)},${q(pass)},${q(host)},$submit)"
}

/** Marca o elemento que a pessoa tocar e guarda o seletor CSS dele em window.__idleboxPick. */
const val PICK_JS = """(function(){if(window.__idleboxPicking)return;window.__idleboxPicking=true;window.__idleboxPick=null;
var tip=document.createElement('div');tip.textContent='IdleBox: toque no número que você quer acompanhar';
tip.style.cssText='position:fixed;top:10px;left:50%;transform:translateX(-50%);z-index:2147483647;background:#111;color:#fff;font:600 14px sans-serif;padding:8px 14px;border-radius:8px;pointer-events:none';
document.documentElement.appendChild(tip);
function sel(el){if(el.id&&document.querySelectorAll('#'+CSS.escape(el.id)).length===1)return '#'+CSS.escape(el.id);
var parts=[];while(el&&el.nodeType===1&&el!==document.body&&el!==document.documentElement){var p=el.parentElement;if(!p)break;
if(el.id&&document.querySelectorAll('#'+CSS.escape(el.id)).length===1){parts.unshift('#'+CSS.escape(el.id));break;}
var same=[].filter.call(p.children,function(c){return c.tagName===el.tagName});
parts.unshift(el.tagName.toLowerCase()+(same.length>1?':nth-of-type('+(same.indexOf(el)+1)+')':''));el=p;}
return (parts.length&&parts[0].charAt(0)==='#'?'':'body > ')+parts.join(' > ');}
function stop(e){e.preventDefault();e.stopPropagation();e.stopImmediatePropagation();}
function done(v){['click','mousedown','mouseup','pointerdown','pointerup','touchstart','touchend'].forEach(function(t){document.removeEventListener(t,h[t],true)});
tip.remove();window.__idleboxPicking=false;window.__idleboxPick=v;}
var h={mousedown:stop,mouseup:stop,pointerdown:stop,pointerup:stop,touchstart:function(){},touchend:function(){},
click:function(e){stop(e);var t=e.target;t.style.outline='3px solid #22d3ee';setTimeout(function(){t.style.outline=''},800);
done(JSON.stringify({sel:sel(t),text:(t.innerText||t.textContent||'').trim().slice(0,80)}));}};
Object.keys(h).forEach(function(t){document.addEventListener(t,h[t],true)});window.__idleboxPickCancel=function(){done('cancel')};})();"""

/** Print da página da conta (JPEG). null se a conta não está desenhada. */
fun capturar(wv: WebView?): ByteArray? {
    if (wv == null || wv.width < 10 || wv.height < 10) return null
    return try {
        val scale = minOf(1f, 1280f / wv.width)
        val bmp = Bitmap.createBitmap((wv.width * scale).toInt(), (wv.height * scale).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(scale, scale)
        wv.draw(c)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bmp.recycle()
        out.toByteArray()
    } catch (_: Throwable) { null }
}

// ============================================================ gráfico pequeno

class Spark(ctx: Context) : View(ctx) {
    var vals: List<Double> = emptyList()
        set(v) { field = v; invalidate() }
    var color: Int = C.ACCENT
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dp(1.5f).toFloat(); strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onDraw(canvas: Canvas) {
        if (vals.size < 2) return
        val w = width.toFloat(); val h = height.toFloat()
        val mx = vals.max(); val mn = vals.min()
        val span = (mx - mn).takeIf { it > 0 } ?: 1.0
        val path = Path()
        vals.forEachIndexed { i, v ->
            val x = i / (vals.size - 1f) * w
            val y = (h - 3 - ((v - mn) / span) * (h - 6)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        line.color = color
        canvas.drawPath(path, line)
        path.lineTo(w, h); path.lineTo(0f, h); path.close()
        fill.shader = LinearGradient(0f, 0f, 0f, h, (color and 0x00FFFFFF) or 0x55000000, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
        canvas.drawPath(path, fill)
    }
}

/** Cor com transparência (0..255). */
fun alpha(c: Int, a: Int): Int = (c and 0x00FFFFFF) or (a shl 24)
