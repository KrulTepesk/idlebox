package com.krul.idlebox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicaTest {
    private fun n(s: String) = Numeros.parse(s)

    @Test fun numerosDaTela() {
        assertEquals(1234567.0, n("1.234.567")!!, 0.001)
        assertEquals(1234567.0, n("1,234,567")!!, 0.001)
        assertEquals(12500.0, n("12,5k")!!, 0.001)
        assertEquals(3_200_000.0, n("3.2M")!!, 0.001)
        assertEquals(1234.0, n("1 234")!!, 0.001)
        assertEquals(15300.0, n("Ouro: 15.300")!!, 0.001)
        assertEquals(1234.5, n("1.234,5")!!, 0.001)
        assertEquals(4200.0, n("XP 4.200")!!, 0.001)
        assertEquals(2_000_000_000.0, n("2 bi")!!, 0.001)
        assertNull(n("sem número"))
        assertNull(n(""))
    }

    @Test fun ganhoPorHora() {
        val t0 = 1_000_000_000L
        // sobe 100 a cada 10 min durante 1 h = 600/h
        val h = (0..6).map { (t0 + it * 600_000L) to (1000.0 + it * 100) }
        assertEquals(600.0, Numeros.perHour(h, t0 + 3_600_000L)!!, 0.5)
        // gastar no meio não conta como prejuízo
        val g = listOf(t0 to 100.0, t0 + 900_000L to 400.0, t0 + 1_800_000L to 50.0, t0 + 3_600_000L to 350.0)
        assertEquals(600.0, Numeros.perHour(g, t0 + 3_600_000L)!!, 0.5)
        // pouco tempo: ainda não dá pra calcular
        assertNull(Numeros.perHour(listOf(t0 to 1.0, t0 + 30_000L to 2.0), t0 + 30_000L))
    }

    @Test fun agendador() {
        val r = Regra("r", "08:00", mutableSetOf(1, 2, 3), "ligar", "todas")
        assertTrue(Agenda.deveRodar(r, "08:00", 1))
        assertFalse(Agenda.deveRodar(r, "08:01", 1))
        assertFalse(Agenda.deveRodar(r, "08:00", 0))
        r.on = false
        assertFalse(Agenda.deveRodar(r, "08:00", 1))
        assertEquals("08:05", Agenda.horaValida("8:05"))
        assertNull(Agenda.horaValida("25:00"))
        assertNull(Agenda.horaValida("abc"))
    }

    @Test fun listas() {
        assertEquals(listOf("inventário cheio", "você morreu"), splitList("Inventário cheio\n você morreu ,"))
        assertEquals("2", iniciais("Conta 2"))
        assertEquals("PR", iniciais("Principal"))
    }

    @Test
    fun userAgentSemWebView() {
        val wv = "Mozilla/5.0 (Linux; Android 14; 23078PND5G Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.135 Mobile Safari/537.36"
        assertEquals(
            "Mozilla/5.0 (Linux; Android 14; 23078PND5G Build/UP1A.231005.007) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36",
            Chrome.ua(wv),
        )
        val chrome = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        assertEquals(chrome, Chrome.ua(chrome))
    }
}
