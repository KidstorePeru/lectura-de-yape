package pe.pagos

import org.junit.Assert.*
import org.junit.Test

class LectorYapeTest {
    private fun leer(t: String, titulo: String = "Confirmación de Pago") = LectorYape.leer(titulo, t)
    private fun espera(t: String, cent: Long, nombre: String?, codigo: String? = null, titulo: String = "Confirmación de Pago") =
        assertEquals(t, LectorYape.Lectura(cent, nombre, codigo), leer(t, titulo))

    @Test fun formatosConocidos() {
        espera("Yape! JUAN PEREZ te envió un pago por S/ 29.87. El cód. de seguridad es: 427", 2987, "JUAN PEREZ", "427")
        espera("Lidia Cas* te envió un pago por S/ 1. El cód. de seguridad es: 296", 100, "Lidia Cas*", "296")
        espera("Nombre A. te envió un pago por S/ 2.5. El cód. de seguridad es: 000", 250, "Nombre A.", "000")
        espera("Juan P. te yapeó S/ 1,250.50", 125050, "Juan P.")
        espera("Te yapeó S/ 5,50 de Pedro Ramos", 550, "Pedro Ramos")
        espera("¡Te han yapeado S/ 50.00 de Juan Perez!", 5000, "Juan Perez")
        espera("Recibiste un pago de S/ 25.00 de Juan Perez", 2500, "Juan Perez")
        espera("Recibiste un yapeo de José Luis por S/ 8.00", 800, "José Luis")
        espera("¡Yapeo recibido! María García te yapeó S/ 10", 1000, "María García")
        espera("Ana Ñañez-O'Brien te ha enviado S/10", 1000, "Ana Ñañez-O'Brien")
        espera("Te yapearon S/ 3", 300, null)
        espera("S/ 12.00", 1200, "Luis Rojas", titulo = "Luis Rojas te yapeó")
        espera("Rosa Quispe\u00A0te envió un pago por S/\u00A07.20", 720, "Rosa Quispe")
    }

    /** Mismo formato que los avisos reales (nombres inventados). */
    @Test fun formatoReal() {
        espera("Pablo Del* te envió un pago por S/ 15.6. El cód. de seguridad es: 522", 1560, "Pablo Del*", "522")
        espera("Sandro La * te envió un pago por S/ 20.8. El cód. de seguridad es: 014", 2080, "Sandro La *", "014")
        espera("MARIA DE LOS ANGELES FERNANDEZ DE CORDOVA QUISPE HUAMAN DE LA TORRE UGARTE te envió un pago por S/ 1,019.5. El cód. de seguridad es: 339",
            101950, "MARIA DE LOS ANGELES FERNANDEZ DE CORDOVA QUISPE HUAMAN DE LA TORRE UGARTE", "339")
        espera("INVERSIONES PROMO CREDITO S.A.C. te envió un pago por S/ 40. El cód. de seguridad es: 101", 4000, "INVERSIONES PROMO CREDITO S.A.C.", "101")
        assertEquals("Yape recibido. 20 soles con 80 céntimos, de sandro la.", Formato.frase(Pago("1", Pago.PAGO, 2080, "Sandro La *", null, 0, ""), true, false))
    }

    @Test fun loQueNoEsPagoRecibido() {
        listOf(
            "Yapeaste S/ 30 a Rosa",
            "Juan Perez te ha solicitado un pago de S/ 50",
            "Juan ha solicitado un pago por S/ 50",
            "Tu código de aprobación es 123456 para tu compra de S/ 80",
            "Gana S/ 100 en el sorteo de Yape",
            "Enviaste un pago por S/ 20 a Luis",
            "Tu préstamo de S/ 500 está listo",
            "Juan te envió un mensaje",
            "Te enviamos S/ 10 de descuento",
            "",
        ).forEach { assertNull(it, leer(it, "Yape")) }
    }

    @Test fun montos() {
        mapOf("1" to 100L, "2.5" to 250L, "1,250" to 125000L, "1.250" to 125000L, "1.250,50" to 125050L, "0.10" to 10L, "10,000.00" to 1000000L)
            .forEach { (s, c) -> assertEquals(s, c, LectorYape.aCentimos(s)) }
        assertEquals("S/ 1,250.05", Formato.soles(125005)); assertEquals("S/ 0.50", Formato.soles(50)); assertEquals("S/ 999.00", Formato.soles(99900))
    }

    @Test fun voz() {
        val p = Pago("1", Pago.PAGO, 150, "Lidia Cas*", "296", 0, "")
        assertEquals("Yape recibido. un sol con 50 céntimos, de lidia cas.", Formato.frase(p, true, false))
        assertEquals("Yape recibido. un sol con 50 céntimos. Código 2, 9, 6.", Formato.frase(p, false, true))
    }

    @Test fun cifrado() {
        val cod = Cripto.nuevoCodigo("https://mi.app"); val a = Cripto.desde(cod)!!; val b = Cripto.desde(" $cod\n")!!
        val m = a.cifrar("Juan ñ S/ 5")
        assertEquals("Juan ñ S/ 5", b.descifrar(m)); assertEquals(a.canal, b.canal); assertFalse(m.contains("Juan"))
        assertNotEquals(m, a.cifrar("Juan ñ S/ 5"))
        assertNull(Cripto.desde(Cripto.nuevoCodigo("https://mi.app"))!!.descifrar(m))
        assertNull(b.descifrar((if (m[20] == 'A') "B" else "A").let { m.replaceRange(20, 21, it) }))
        assertNull(b.descifrar("hola")); assertNull(Cripto.desde("cualquier cosa")); assertNull(Cripto.desde(null)); assertEquals("https://mi.app", b.servidor)
        assertNull(Cripto.desde(cod.substringBefore("@"))); assertNull(Cripto.desde(cod + "/x?y"))
    }
}
