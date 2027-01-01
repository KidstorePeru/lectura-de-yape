package pe.pagos

import java.text.Normalizer
import kotlin.math.abs

/** Reglas comunes a las pantallas y los servicios. No dependen de Android para poder probarlas. */
object Reglas {
    const val DIEZ_MIN = 10 * 60_000L

    /** Mismo nombre, monto y código en menos de 10 minutos: podría ser el mismo yapeo avisado dos veces. */
    fun repetidos(l: List<Pago>): Set<String> = l.filter { it.tipo == Pago.PAGO && it.codigo != null }
        .groupBy { Triple(it.nombre, it.centimos, it.codigo) }.values
        .flatMap { g -> g.sortedBy(Pago::hora).zipWithNext().filter { (a, b) -> b.hora - a.hora < DIEZ_MIN }.map { it.second.id } }.toSet()

    private val TILDES = Regex("\\p{Mn}+"); private val ESPACIOS = Regex("\\s+"); private val MILES = Regex(",(?=\\d{3})"); private val CODIGO = Regex("^cod(igo|\\.)? ?(?=\\d)")
    private fun plano(s: String) = TILDES.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), "")

    /** Busca por nombre (con o sin tildes), código exacto o monto, tal como se ven ("Código 427", "S/ 1,250.50"), sin comas o con coma decimal. */
    fun coincide(p: Pago, buscado: String): Boolean {
        val q = CODIGO.replace(ESPACIOS.replace(plano(buscado.trim()), " "), "")
        if (p.tipo == Pago.OCULTO) return q.isEmpty() || q in plano(p.texto)
        val monto = MILES.replace(q.replace(" ", ""), "").replace(',', '.')
        return q.isEmpty() || q in plano(p.nombre.orEmpty()) || p.codigo == q ||
            (p.tipo == Pago.PAGO && monto.isNotEmpty() && monto in plano(Formato.soles(p.centimos)).replace(",", "").replace(" ", ""))
    }

    /**
     * Cuánto hace de un pago. [desfase]: cuánto adelanta o atrasa el reloj del otro celular.
     * [llego]: cuándo lo recibió el servidor, que no depende de ese reloj.
     */
    fun edad(hora: Long, llego: Long, ahora: Long, desfase: Long) = maxOf(0, ahora - llego, ahora - hora + desfase)
    /** Uno viejo no se lee en voz alta: confundiría con uno recién llegado. */
    fun atrasado(edad: Long) = edad > DIEZ_MIN

    fun desfase(horaDelOtro: Long, real: Long) = (horaDelOtro - real).let { if (abs(it) > 60_000) it else 0 }

    private val ESPERAS = longArrayOf(2, 5, 10, 20, 40, 80, 120)
    /** Segundos hasta el siguiente intento de envío: cada vez más, pero nunca más de 2 minutos. */
    fun espera(fallos: Int) = ESPERAS[fallos.coerceIn(0, ESPERAS.lastIndex)]
}
