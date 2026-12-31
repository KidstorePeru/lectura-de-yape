package pe.pagos

/** Convierte el texto de una notificación de Yape en datos de pago. No depende de Android para poder probarlo. */
object LectorYape {
    const val PAQUETE = "com.bcp.innovacxion.yapeapp"

    data class Lectura(val centimos: Long, val nombre: String?, val codigo: String?)

    private val I = RegexOption.IGNORE_CASE
    private val MONTO = Regex("""(?:S/\.?|PEN)\s*(\d(?:[\d.,]*\d)?)""", I)
    private val CODIGO = Regex("""c[oó]d(?:igo|\.)?\s*(?:de\s+)?seguridad\s*(?:es)?\s*:?\s*(\d{3})(?!\d)""", I)

    /** Dinero que sale, cobros que otros te piden, claves de compra y publicidad: nunca son un pago recibido. */
    private val DESCARTAR = Regex(
        """\b(?:yapeaste|enviaste|pagaste|transferiste|realizaste|recargaste|solicit\w*|te\s+(?:est[aá]\s+)?pid\w+|aprobaci[oó]n|sorteo|promo\w*|gana(?:ste)?|cashback|pr[eé]stamo|cr[eé]dito|devolver)""", I)

    /** Texto real de Yape. Se acepta sin mirar DESCARTAR: el nombre de un negocio puede contener "promo" o "crédito". */
    private val CONFIRMACION = Regex("""^.{2,120}?\s+te\s+envi[oó]\s+un\s+pago\s+por\s+S/\s*\d""", I)

    private const val VERBO =
        """(?:ha\s+|han\s+|acaba\s+de\s+|acaban\s+de\s+)?(?:yape(?:ó|o|aron|ado|ar)|envi(?:ó|o|aron|ado|ar)|transfiri(?:ó|o|eron)|transferido|pag(?:ó|o|aron|ado)|hizo\s+un\s+(?:pago|yapeo))"""
    private val ENTRANTE = Regex("""\bte\s+$VERBO(?![a-záéíóúñ])|\brecibiste\b|\bhas\s+recibido\b|\b(?:pago|yapeo|yape)\s+recibido\b|\bte\s+lleg[oó]\b""", I)
    private val NOMBRE_ANTES = Regex("""^(.{2,120}?)\s+te\s+$VERBO(?![a-záéíóúñ])""", I)
    private val NOMBRE_DESPUES = Regex("""\bde\s+(?:parte\s+de\s+)?(?!S/|PEN|seguridad)(\p{L}[\p{L}.*' -]{1,69}?)(?=\s+por\b|\s*[,;:!]|\s+S/|\.\s|\.?$|\s+el\s+c[oó]d)""", I)
    private val SALUDO = Regex("""^\s*[¡!]*\s*(?:yape(?:o)?(?:\s+recibido)?|confirmaci[oó]n\s+de\s+pago)\s*[!:.]+\s*""", I)

    fun leer(titulo: String?, texto: String?): Lectura? {
        val cuerpo = limpiar(texto)
        val todo = limpiar(listOfNotNull(titulo, texto).joinToString(". "))
        if (!CONFIRMACION.containsMatchIn(cuerpo) && (DESCARTAR.containsMatchIn(todo) || !ENTRANTE.containsMatchIn(todo))) return null
        val monto = (MONTO.find(cuerpo) ?: MONTO.find(todo))?.groupValues?.get(1)?.let(::aCentimos) ?: return null
        if (monto <= 0) return null
        return Lectura(monto, nombre(cuerpo) ?: NOMBRE_ANTES.find(limpiar(titulo))?.groupValues?.get(1), CODIGO.find(todo)?.groupValues?.get(1))
    }

    private fun limpiar(s: String?) = s.orEmpty().replace(Regex("""[\s\u00A0\u202F]+"""), " ").trim()

    private fun nombre(t: String): String? {
        val sin = SALUDO.replace(t, "")
        val n = (NOMBRE_ANTES.find(sin) ?: NOMBRE_DESPUES.find(sin))?.groupValues?.get(1)?.trim(' ', '¡', '!', ',', ':')
        return n?.takeIf { it.length >= 2 && it.any(Char::isLetter) }
    }

    /** "1,250.50", "5,50", "1.250,50", "1,250" y "15" se entienden todos bien. */
    fun aCentimos(s: String): Long? {
        val corte = s.indexOfLast { it == '.' || it == ',' }
        val decimales = if (corte >= 0) s.length - corte - 1 else 0
        val (entero, dec) = if (decimales in 1..2) s.substring(0, corte) to s.substring(corte + 1).padEnd(2, '0') else s to "00"
        val e = entero.filter(Char::isDigit)
        if (e.isEmpty() || e.length > 9) return null
        return e.toLong() * 100 + dec.toLong()
    }
}

object Formato {
    fun soles(centimos: Long): String {
        val miles = (centimos / 100).toString().reversed().chunked(3).joinToString(",").reversed()
        return "S/ $miles.${(centimos % 100).toString().padStart(2, '0')}"
    }

    fun hablado(centimos: Long): String {
        val s = centimos / 100; val c = centimos % 100
        val soles = if (s == 1L) "un sol" else "$s soles"
        val cent = if (c == 1L) "un céntimo" else "$c céntimos"
        return when { c == 0L -> soles; s == 0L -> cent; else -> "$soles con $cent" }
    }

    fun frase(p: Pago, conNombre: Boolean, conCodigo: Boolean): String {
        if (p.tipo == Pago.PRUEBA) return "Prueba recibida. La conexión funciona."
        if (p.tipo == Pago.OCULTO) return "Atención. Llegó un aviso de Yape, pero no se pudo leer. Revisa la aplicación de Yape."
        val nombre = p.nombre?.replace("*", "")?.trim()?.lowercase()
        return buildString {
            append("Yape recibido. ").append(hablado(p.centimos))
            if (conNombre && !nombre.isNullOrEmpty()) append(", de ").append(nombre)
            append('.')
            if (conCodigo && p.codigo != null) append(" Código ").append(p.codigo.toList().joinToString(", ")).append('.')
        }
    }
}
