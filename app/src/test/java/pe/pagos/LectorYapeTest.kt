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
        espera("Yape! te envió un pago por S/ 5", 500, null)
        espera("Ana Ruiz te envió un pago por S/. 20", 2000, "Ana Ruiz")
        espera("🎉 Ana Ruiz te envió un pago por S/ 5", 500, "Ana Ruiz")
        espera("Yape!\nANA RUIZ te envió un pago por S/ 5\nEl cód. de seguridad es: 4271", 500, "ANA RUIZ", "4271")
    }

    /** Si Yape cambia un poco la frase, los pagos verdaderos se siguen leyendo. */
    @Test fun otrasPalabras() {
        espera("ANA RUIZ te envió un pago de 20 soles. El cód. de seguridad es: 427", 2000, "ANA RUIZ", "427")
        espera("ANA RUIZ te realizó un pago por S/ 20. El cód. de seguridad es: 427", 2000, "ANA RUIZ", "427")
        espera("ANA RUIZ te hizo un yapeo por S/ 20. El cód. de seguridad es: 427", 2000, "ANA RUIZ", "427")
        espera("ANA RUIZ te mandó un pago por S/ 20. El cód. de seguridad es: 427", 2000, "ANA RUIZ", "427")
        espera("ANA RUIZ te envió S/20.00 (Plin)", 2000, "ANA RUIZ")
        espera("Juan Perez te mandó S/ 20", 2000, "Juan Perez", titulo = "Yape")
        espera("Recibiste S/ 20 de Vale Torres", 2000, "Vale Torres", titulo = "Yape")
        espera("Juan Perez te plineó S/ 20", 2000, "Juan Perez", titulo = "Yape")
        espera("¡Te llegaron! S/ 20 de Juan Perez", 2000, "Juan Perez", titulo = "Yape")
        espera("Te llegaron S/ 20 de Juan Perez. Tu saldo es S/ 500", 2000, "Juan Perez", titulo = "Yape")
        espera("¿Sabes quién te yapeó? Juan Perez te envió S/ 20", 2000, "Juan Perez", titulo = "Yape")
        espera("Juan Perez te yapeó S/ 20. ¿Quieres agradecerle?", 2000, "Juan Perez", titulo = "Yape")
    }

    /** El nombre de un negocio puede traer palabras que en otro lugar indican publicidad o cobros. */
    @Test fun nombresConPalabrasProhibidas() {
        espera("GANADERIA EL SOL te yapeó S/ 50", 5000, "GANADERIA EL SOL", titulo = "Yape")
        espera("PROMOTORA LIMA te envió S/ 50", 5000, "PROMOTORA LIMA", titulo = "Yape")
        espera("CREDITO MOTOS SAC te pagó S/ 50", 5000, "CREDITO MOTOS SAC", titulo = "Yape")
        espera("DEVOLVER SAC te pagó S/ 50", 5000, "DEVOLVER SAC", titulo = "Yape")
        espera("Ventas y Pagos EIRL te yapeó S/ 15", 1500, "Ventas y Pagos EIRL", titulo = "Yape")
        espera("OFERTAS DEL MES SAC te yapeó S/ 15", 1500, "OFERTAS DEL MES SAC", titulo = "Yape")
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
            "Recarga tu celular desde S/ 5",
            "Tu pago de S/ 50 a Luz del Sur fue exitoso",
            "Paga tus servicios y participa por S/ 1,000",
            "Tu recibo de luz por S/ 80 vence hoy",
            "Rosa te envió un cobro por S/ 20",
            "Rosa te envió un recordatorio de pago por S/ 50",
            "Rosa te envió un pedido de pago por S/ 50",
            "Rosa te envió una solicitud de pago por S/ 50",
            "Te llegó tu recibo de Luz del Sur por S/ 85.50. Págalo desde Yape",
            "Te llegó un cupón de S/ 10 para tu próxima compra",
            "¡Recibiste un cupón de S/ 10 de descuento en Yape Tienda!",
            "¡Has recibido un bono de S/ 5 para usar en Yape Tienda!",
            "Recibiste S/ 20 de descuento en tu próxima recarga",
            "Te llegó un vale de S/ 20 para Tambo",
            "Recibiste una cotización de S/ 120",
            "Te llegó tu estado de cuenta. Tu cuota es S/ 120.00",
            "Te yapeamos S/ 5 por invitar a un amigo",
            "Pago recibido por Luz del Sur: S/ 85.50",
            "Tu código de seguridad es 123456. No lo compartas con nadie",
            "Ingresa con tu clave: el código de seguridad es 123456",
            "Tu código de seguridad es 482913",
            "¡Recibiste una oferta! S/ 5,000 listos para tu negocio",
            "Te llegó un beneficio: pizza a S/ 15",
            "Juan te envió una invitación para juntar S/ 200",
            "¡Llegó Cyber Wow! Laptops a S/ 999",
            "Yapea hoy y recibe S/ 5 en tu Yape",
            "¿Recibiste un yapeo de S/ 20? Compártelo con tus amigos",
            "Hoy recibiste 25 yapeos por S/ 350",
            "Hoy te enviaron 25 yapeos por S/ 350",
            "Resumen del día: se te abonó S/. 350 en 12 yapeos",
            "Te llegaron tus entradas para el partido por S/ 70",
            "¡Te llegaron los combos desde S/ 9.90!",
            "Esta semana recibiste S/ 1,350.00 en 40 yapeos",
            "Tu yapeo a Rosa Diaz por S/ 30 fue exitoso. El cód. de seguridad es: 427",
            "No se pudo realizar el yapeo de S/ 20. Inténtalo de nuevo",
            "",
        ).forEach { assertNull(it, leer(it, "Yape")); assertFalse(it, LectorYape.dudoso("Yape", it)) }
    }

    /** Podrían ser pagos con otra redacción, o anulaciones: no se cuentan como dinero, pero se avisa que los revisen. */
    @Test fun loDudosoSeAvisa() {
        listOf(
            "Nuevo yapeo de Juan Perez por S/ 20",
            "Nuevo yapeo de ANA RUIZ: S/ 20.00. Cód. de seguridad: 427",
            "¡Yapeo exitoso! S/ 20 de ANA RUIZ. Cód. de seguridad: 427",
            "Tienes un nuevo pago de ANA RUIZ por S/ 20. Cód. de seguridad: 427",
            "ANA RUIZ pagó tu solicitud de S/ 20",
            "ANA RUIZ te pagó S/ 20 que le solicitaste",
            "ANA RUIZ te yapeó S/ 20. ¡Ya puedes pedir tu préstamo!",
            "Te yapearon S/ 50 de CREDITO MOTOS SAC",
            "Te enviaron una devolución de S/ 20",
            "ANA RUIZ te envió un pago por S/ 20 y fue anulado",
            "ANA RUIZ te envió un pago por S/ 5. El cód. de seguridad es: 427\nROSA DIAZ te envió un pago por S/ 8. El cód. de seguridad es: 111",
            "¡Te llegó un yapeo! Ábrelo en la app",
            "Tienes un nuevo yapeo: S/ 20.00 de Ana",
            "Abono de S/ 20",
            "Se acreditó S/ 20 en tu cuenta",
            "El pago recibido por S/ 20 fue anulado",
            "ANA RUIZ te devolvió S/ 20",
            "Nuevo yape: S/ 20 de Ana Ruiz",
            "Ingresaron S/ 20 a tu Yape",
            "Ana Ruiz te yapeó. Ábrelo para ver el monto",
            "Ventas Perez te yapeó S/ 20. Ya tienes 5 yapeos",
            "Ventas Perez te yapeó S/ 20\n5 yapeos hoy",
            "Hoy Juan Perez te envió S/ 60 por 3 pagos pendientes",
            "Hoy Juan Perez te hizo un yapeo por S/ 20. Mira tus yapeos",
            "Recibiste un yapeo de Comercial Hoy por S/ 20. Mira tus pagos",
        ).forEach { assertNull(it, leer(it, "Yape")); assertTrue(it, LectorYape.dudoso("Yape", it)) }
    }

    /** El nombre de quien paga no puede cambiar el monto. */
    @Test fun nombresConNumeros() {
        espera("OPEN 24 HORAS S.A.C. te envió un pago por S/ 40. El cód. de seguridad es: 101", 4000, "OPEN 24 HORAS S.A.C.", "101")
        espera("CARPEN 2000 EIRL te envió un pago por S/ 15", 1500, "CARPEN 2000 EIRL")
        espera("INVERSIONES S/ 1 SAC te envió un pago por S/ 8", 800, "INVERSIONES S/ 1 SAC")
        espera("MINIMARKET OPEN 365 te yapeó S/ 12.5", 1250, "MINIMARKET OPEN 365")
        espera("PEN 7 SAC te yapeó S/ 9", 900, "PEN 7 SAC")
        espera("Descuentos Perú te envió un pago por S/ 30. El cód. de seguridad es: 212", 3000, "Descuentos Perú", "212")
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

    private fun pago(id: String, hora: Long, cent: Long = 1560, nombre: String? = "Pablo Del*", codigo: String? = "522", tipo: String = Pago.PAGO) = Pago(id, tipo, cent, nombre, codigo, hora, "")

    /** Un aviso puede traer un texto largo, uno corto y una lista de líneas: se usa el que se entienda. Si no, ese pago se perdería. */
    @Test fun textoDelAviso() {
        fun elige(vararg t: String?) = LectorYape.elegir("Confirmación de Pago", t.toList())
        val uno = "ANA RUIZ te envió un pago por S/ 5. El cód. de seguridad es: 427"; val dos = "$uno\nROSA DIAZ te envió un pago por S/ 8. El cód. de seguridad es: 111"
        assertEquals("corto", elige(null, "corto", null)); assertEquals("corto", elige("  ", "corto", null))
        assertEquals("largo", elige("largo", "corto", null)); assertNull(elige(null, null, null))
        assertEquals(uno, elige("", uno, null)); assertEquals(uno, elige("¡Gracias por usar Yape!", uno, null)); assertEquals(uno, elige(uno, "¡Gracias por usar Yape!", dos))
        assertEquals(dos, elige(null, "2 avisos nuevos", dos)); assertTrue(LectorYape.dudoso("Yape", dos)); assertEquals(uno, elige(null, "1 aviso nuevo", uno))
    }

    @Test fun pagosRepetidos() {
        val min = 60_000L
        assertEquals(setOf("b"), Reglas.repetidos(listOf(pago("b", 9 * min), pago("a", 0), pago("c", 30 * min))))
        assertEquals(emptySet<String>(), Reglas.repetidos(listOf(pago("a", 0), pago("b", min, codigo = "523"), pago("c", min, cent = 1), pago("d", min, codigo = null), pago("e", min, codigo = null))))
    }

    @Test fun busqueda() {
        val p = pago("a", 0, 125050, "José Muñoz")
        listOf("", "jose", "MUÑOZ", "munoz", "522", "1250.5", "1,250.50", "S/ 1,250.50", "s/1250", " 1 250 ", "1250,50", "S/1,250", "Código 522", "cod. 522", "jose  munoz").forEach { assertTrue(it, Reglas.coincide(p, it)) }
        listOf("pedro", "52", "1251", "9,").forEach { assertFalse(it, Reglas.coincide(p, it)) }
        val raro = Pago("b", Pago.OCULTO, 0, null, null, 0, "Yape\nNuevo abono de Rosa Díaz")
        assertTrue(Reglas.coincide(raro, "rosa diaz")); assertFalse(Reglas.coincide(raro, "0.00"))
    }

    /** Un reloj mal puesto en cualquiera de los celulares no debe dejar mudo un pago recién llegado. */
    @Test fun pagosAtrasados() {
        val min = 60_000L; val t = 1_000_000 * min
        assertEquals(min, Reglas.edad(t - min, t, t, 0)); assertEquals(0L, Reglas.edad(t + min, t, t, 0))
        assertFalse(Reglas.atrasado(Reglas.edad(t - min, t, t, 0))); assertTrue(Reglas.atrasado(Reglas.edad(t - 11 * min, t, t, 0)))
        // Reloj del otro celular 30 min atrasado: uno de ahora no parece viejo, y uno de hace 15 min sí lo es.
        val lento = Reglas.desfase(t - 30 * min, t)
        assertEquals(0L, Reglas.edad(t - 30 * min, t, t, lento)); assertEquals(15 * min, Reglas.edad(t - 45 * min, t, t, lento))
        // Adelantado 30 min: lo que lleva en el servidor dice la verdad.
        assertEquals(12 * min, Reglas.edad(t + 18 * min, t - 12 * min, t, Reglas.desfase(t + 30 * min, t)))
        // Reloj una hora adelantado y 40 min sin internet: el pago de hace 40 min no es nuevo.
        assertEquals(40 * min, Reglas.edad(t + 20 * min, t, t, Reglas.desfase(t + 60 * min, t)))
        assertEquals(0L, Reglas.desfase(t + 20_000, t)); assertEquals(20 * min, Reglas.desfase(t + 20 * min, t))
    }

    @Test fun avisoAtrasado() {
        val p = Pago("1", Pago.PAGO, 1500, "Ana Sol*", null, 0, "")
        assertEquals("Yape recibido. 15 soles, de ana sol.", Formato.frase(p, true, false, 119_000))
        assertEquals("Aviso atrasado, de hace 2 minutos. Yape recibido. 15 soles, de ana sol.", Formato.frase(p, true, false, 120_000))
    }

    @Test fun reintentos() = assertEquals(listOf(2L, 5L, 10L, 20L, 40L, 80L, 120L, 120L), (listOf(0, 1, 2, 3, 4, 5, 6, 900)).map(Reglas::espera))

    /** Si cambia la dirección del servidor, la clave se conserva. */
    @Test fun mudanza() {
        val a = Cripto.nuevoCodigo("https://uno.app"); val b = Cripto.mudar(a, "https://dos.app")
        assertEquals("https://dos.app", Cripto.desde(b)!!.servidor); assertEquals(Cripto.desde(a)!!.canal, Cripto.desde(b)!!.canal)
        assertEquals("https://dos.app", Cripto.desde(Cripto.mudar(null, "https://dos.app"))!!.servidor)
    }
}
