package pe.pagos

/** Convierte el texto de una notificación de Yape en datos de pago. No depende de Android para poder probarlo. */
object LectorYape {
    const val PAQUETE = "com.bcp.innovacxion.yapeapp"

    data class Lectura(val centimos: Long, val nombre: String?, val codigo: String?)

    private val I = RegexOption.IGNORE_CASE
    private const val CIFRA = """(\d(?:[\d.,]*\d)?)"""
    private val MONTO = Regex("""(?:S/\.?|\bPEN)\s*$CIFRA""", I)
    private val MONTO_EN_PALABRAS = Regex("""$CIFRA\s*(?:nuevos\s+)?soles\b""", I)
    private val CODIGO = Regex("""c[oó]d(?:igo|\.)?\s*(?:de\s+)?seguridad\s*(?:es)?\s*:?\s*(\d{3,6})(?!\d)""", I)

    /** Dinero que sale, cobros que otros te piden, recibos, claves de compra y publicidad: no son un pago recibido. */
    private val DESCARTAR = Regex(
        """\b(?:yapeaste|enviaste|pagaste|transferiste|realizaste|recargaste|solicit\w*|te\s+(?:est[aá]\s+)?pid\w+|pedido\s+de|cobr(?:o|os|ar|anza)|recordatorio|aprobaci[oó]n|""" +
            """tu\s+(?:pago|compra|recarga|transferencia)|(?:tu\s+yapeo|(?:pago|yapeo)\s+exitoso)\s+a|falta\s+de\s+saldo|saldo\s+insuficiente|(?:pago|yapeo)\s+recibido\s+por\s+(?!S/|PEN\b|\d)|recibos?|facturas?|boletas?|cuotas?|deudas?|venc\w+|p[aá]gal[oa]s?|""" +
            """sorteos?|promo(?:s|ci[oó]n|ciones)?|gana(?:s|ste|r)?|cashback|cup[oó]n(?:es)?|(?:un|tu)\s+vale|vales\s+de|descuentos?|regalos?|premios?|bonos?|pr[eé]stamos?|cr[eé]ditos?|cotizaci[oó]n(?:es)?)\b""", I)
    /** Un pago que se deshizo: no se cuenta, pero hay que saberlo. */
    private val ANULADO = Regex("""\b(?:anulad[oa]s?|cancelad[oa]s?|rechazad[oa]s?|revertid[oa]s?|devuelt[oa]s?|devoluci[oó]n|devolver|devolvi(?:ó|o|eron))\b""", I)

    /** Texto real de Yape. Se acepta sin mirar DESCARTAR: el nombre de un negocio puede contener "promo" o "crédito". */
    private val CONFIRMACION = Regex("""^.{2,160}\s+te\s+envi[oó]\s+un\s+pago\s+por\s+S/\s*$CIFRA""", I)

    private const val VERBO =
        """(?:ha\s+|han\s+|acaba\s+de\s+|acaban\s+de\s+)?(?:(?:yape|envi|mand|realiz|deposit|abon|pline)(?:ó|o|aron|ado|ar)|transfiri(?:ó|o|eron)|transferido|pag(?:ó|o|aron|ado)|hizo\s+un\s+(?:pago|yapeo))"""
    private val ENTRANTE = Regex("""\bte\s+$VERBO(?![a-záéíóúñ])|\brecibiste\b|\bhas\s+recibido\b|\b(?:pago|yapeo|yape)\s+recibido\b|\bte\s+lleg[oó]\b|\bte\s+llegaron\b(?=[^\p{L}\p{N}]+(?:(?:los|tus|por\s+(?:yape|plin))\s+)?(?:S/|PEN\b|\d[\d.,]*\s*soles\b))""", I)
    /** "Te llegó una oferta", "te envió una invitación": lo que llega no es dinero. */
    private val OTRA_COSA = Regex("""\b(?:te\s+(?:lleg(?:[oó]|aron)|envi[oó]|mand[oó])|recibiste|has\s+recibido)[\s:!]+(?:(?:una?|el|la|los|las|tus?|\d+)\s+)?(?:nuev[oa]s?\s+)?(?:ofertas?|beneficios?|sorpresas?|oportunidad|invitaci[oó]n|mensajes?|tarjetas?|acceso|opci[oó]n|opciones|puntos?|yapeos|pagos)\b""", I)
    /** "Hoy recibiste 25 yapeos por S/ 350": no es un pago nuevo. */
    private val RESUMEN = Regex("""^\D*\b(?:hoy|ayer|semana\w*|mes|mensual|resumen|ventas)\b.*\b(?:\d+|en|tus|total\s+de|varios)\s+(?:yapeos|pagos)\b""", I)
    /** Habla de un solo pago, aunque también cuente otros: "Ventas Perez te yapeó S/ 20. Ya tienes 5 yapeos". */
    private val UNO = Regex("""\bte\s+(?!han\b|acaban\b|\w*ron\b)$VERBO(?![a-záéíóúñ])(?!\s+\d+\s+(?:yapeos|pagos)\b)(?!\s+(?:S/\.?|PEN)\s*$CIFRA\s+(?:en|por|de)\s+(?:tus\s+)?\d+\s+yapeos\b)|\b(?:recibiste|has\s+recibido|te\s+lleg[oó])\s+un\s+(?:nuevo\s+)?(?:pago|yapeo|yape|plin)\b""", I)
    /** Dice sin rodeos que llegó dinero. Si además trae una palabra de DESCARTAR, quizá es publicidad pegada a un pago verdadero. */
    private val FIRME = Regex("""\bte\s+$VERBO\s+(?:un\s+(?:pago|yapeo|yape)\s+)?(?:(?:por|de)\s+)?(?:S/|PEN\b|\d)|\b(?:recibiste|has\s+recibido|te\s+lleg(?:[oó]|aron))\s+(?:S/|PEN\b|\d|(?:un|tu)\s+(?:pago|yapeo|yape)\b)|\b(?:pago|yapeo|yape)\s+recibido\b(?!\s+por\s+(?!S/|PEN\b|\d))|\b(?:pag|complet|acept)[oó]\s+tu\s+(?:solicitud|cobro)""", I)
    private val REGALO = Regex("""$CIFRA\s*(?:soles\s+)?(?:de|en)\s+(?:descuento|cashback|regalo|bono|premio)\b""", I)
    private val YAPEO = Regex("""\b(?:yape(?:os?|aron|ado|ó)|pagos?|dinero)(?![a-záéíóúñ])""", I)
    /** Claves para entrar o comprar: no se reenvían a ningún lado. */
    private val CLAVE = Regex("""\b(?:compart\w*|claves?|token|autoriz\w*|verific\w*|compras?|ingres[ae]r?|contrase\w*)""", I)
    /** Habla de dinero que ya llegó, aunque no con las palabras conocidas. */
    private val PARECE_PAGO = Regex("""\b(?:yape(?:o|os|ó)|yape(?:\s+de\s+|\s*:\s*)(?:S/|PEN\b|\d)|nuevo\s+yape[^\p{L}\p{N}]+(?:S/|PEN\b|\d)|pag[oó]s?|cobraste|abon(?:[oó]|ad[oa]|aron)|dep[oó]sit(?:[oó]|ad[oa]|aron)|transferencia|transfiri|envi[oó]|mand[oó]|recibi(?:do|da|ste|ó|eron)|acredit|""" +
        """ingres(?:[oó]|ad[oa]|aron)|lleg(?:[oó]|aron)\s*:?\s*(?:S/|PEN\b|\d|(?:tu\s+)?(?:dinero|plata))|(?:dinero|plata)\s+(?:ya\s+)?lleg[oó])""", I)
    private val PUBLICIDAD = Regex("""\b(?:tu\s+(?:pago|yapeo|compra|recarga|transferencia)|exitos[oa]|servicios?|recargas?|compras?|ahorr\w*|aprovech\w*|particip\w*|(?:desde|hasta)\s+S/|ofertas?|gratis|entradas|d[oó]lares|seguros?|vence\w*|cuotas?|deudas?|recibos?|invit\w*|tiendas?|tu\s+l[ií]mite|tu\s+primer|acumul\w*|alcanc[ií]a|no\s+se\s+pudo|no\s+pudimos)""", I)
    private val NOMBRE_ANTES = Regex("""^(.{2,120}?)\s+te\s+$VERBO(?![a-záéíóúñ])""", I)
    private val NOMBRE_DESPUES = Regex("""\bde\s+(?:parte\s+de\s+)?(?!S/|PEN|seguridad)(\p{L}[\p{L}.*' -]{1,69}?)(?=\s+por\b|\s*[,;:!]|\s+S/|\.\s|\.?$|\s+el\s+c[oó]d)""", I)
    private val VARIOS = Regex("""\bte\s+envi[oó]\s+un\s+pago\s+por\b""", I)
    private val SALUDO = Regex("""^\s*[¡!]*\s*(?:yape(?:o)?(?:\s+recibido)?|confirmaci[oó]n\s+de\s+pago)\s*[!:.]+\s*""", I)

    fun leer(titulo: String?, texto: String?): Lectura? {
        val cuerpo = limpiar(texto); val todo = unir(titulo, cuerpo)
        if (VARIOS.findAll(cuerpo).take(2).count() > 1) return null // dos pagos en un solo aviso: mejor que lo revisen
        val conocido = CONFIRMACION.find(cuerpo)
        if (conocido != null) { if (ANULADO.find(cuerpo, conocido.range.last) != null) return null }
        else {
            val resto = unir(titulo, sinNombre(cuerpo))
            if (!ENTRANTE.containsMatchIn(todo) || OTRA_COSA.containsMatchIn(todo) || RESUMEN.containsMatchIn(todo) || DESCARTAR.containsMatchIn(resto) || ANULADO.containsMatchIn(resto)) return null
        }
        // El monto es el que sigue a "te envió": el nombre de un negocio también puede traer números.
        val tras = ENTRANTE.find(cuerpo)?.let { MONTO.find(cuerpo, it.range.last) }
        val monto = (conocido ?: tras ?: MONTO.find(cuerpo) ?: MONTO.find(todo) ?: MONTO_EN_PALABRAS.find(todo))?.groupValues?.get(1)?.let(::aCentimos) ?: return null
        if (monto <= 0) return null
        return Lectura(monto, nombre(cuerpo) ?: NOMBRE_ANTES.find(limpiar(titulo))?.groupValues?.get(1), CODIGO.find(todo)?.groupValues?.get(1))
    }

    /** No se entendió, pero podría ser un pago (o uno que se anuló): conviene avisar que lo revisen en Yape antes que callarlo. */
    fun dudoso(titulo: String?, texto: String?): Boolean {
        val cuerpo = limpiar(texto); val todo = unir(titulo, cuerpo); val resto = unir(titulo, sinNombre(cuerpo))
        val monto = MONTO.containsMatchIn(todo) || MONTO_EN_PALABRAS.containsMatchIn(todo)
        return when {
            (RESUMEN.containsMatchIn(todo) && !UNO.containsMatchIn(todo)) || (OTRA_COSA.containsMatchIn(todo) && !FIRME.containsMatchIn(todo)) -> false
            DESCARTAR.containsMatchIn(resto) -> monto && FIRME.containsMatchIn(todo) && !REGALO.containsMatchIn(todo)
            ANULADO.containsMatchIn(resto) -> monto
            // El código de un pago tiene 3 cifras: uno más largo y suelto es una clave, y no sale de este celular.
            !monto && (CODIGO.find(todo)?.groupValues?.get(1)?.length ?: 0) > 3 && !ENTRANTE.containsMatchIn(todo) -> false
            CODIGO.containsMatchIn(todo) && !CLAVE.containsMatchIn(todo) -> true
            ENTRANTE.containsMatchIn(todo) -> monto || YAPEO.containsMatchIn(todo)
            else -> monto && PARECE_PAGO.containsMatchIn(todo) && !PUBLICIDAD.containsMatchIn(todo)
        }
    }

    /** De los textos que trae un aviso, el primero que se entienda como pago; si ninguno, el que podría serlo; si no, el primero que diga algo. */
    fun elegir(titulo: String?, textos: List<String?>): String? =
        textos.firstOrNull { leer(titulo, it) != null } ?: textos.firstOrNull { !it.isNullOrBlank() && dudoso(titulo, it) } ?: textos.firstOrNull { !it.isNullOrBlank() }

    private fun unir(titulo: String?, cuerpo: String) = listOf(limpiar(titulo), cuerpo).filter { it.isNotEmpty() }.joinToString(". ")
    /** El nombre de un negocio puede contener "crédito" o "promo": eso no cuenta para descartar su pago. */
    private fun sinNombre(t: String) = NOMBRE_ANTES.find(t)?.groups?.get(1)?.takeIf { g -> g.value.none { it in ":;!?¡¿" } }?.let { t.removeRange(it.range) } ?: t
    /** Sin las preguntas: "¿Recibiste un yapeo de S/ 20?" no dice que haya llegado. */
    private fun limpiar(s: String?) = s.orEmpty().replace(Regex("""[\s\u00A0\u202F]+"""), " ").replace(Regex("""¿[^?¿]*\?"""), "").trim()

    private fun nombre(t: String): String? {
        val sin = SALUDO.replace(t, "")
        val n = (NOMBRE_ANTES.find(sin) ?: NOMBRE_DESPUES.find(sin))?.groupValues?.get(1)?.trimStart { !it.isLetterOrDigit() }?.trim(' ', '!', ',', ':')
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

    /** [edad]: cuánto hace que llegó, en ms. Si el aviso se demoró, lo dice: así nadie lo confunde con el cliente que tiene delante. */
    fun frase(p: Pago, conNombre: Boolean, conCodigo: Boolean, edad: Long): String {
        val minutos = edad / 60_000
        return (if (minutos < 2) "" else "Aviso atrasado, de hace $minutos minutos. ") + frase(p, conNombre, conCodigo)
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
