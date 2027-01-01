package pe.pagos

import android.app.Notification
import android.content.ComponentName
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import java.security.MessageDigest
import kotlin.math.abs

/** Recibe de Android los avisos y mira únicamente los de Yape. */
class ServicioLectura : NotificationListenerService() {
    private var dejarRed: (() -> Unit)? = null

    override fun onListenerConnected() {
        conectado.value = true; activa = this
        Latido.programar(this)
        // Recupera avisos que llegaron mientras el servicio estaba apagado.
        deYape().forEach(::procesar); despejar()
        if (dejarRed == null) dejarRed = Red.vigilar(this, Envio::sinRed) { Envio.ahora(this, forzarLatido = Envio.error.value != null) }
        Envio.ahora(this)
    }

    override fun onListenerDisconnected() {
        dejarRed?.invoke(); dejarRed = null
        if (activa != null && activa !== this) return // Android ya conectó otra en su lugar
        conectado.value = false; activa = null
        // Si no vuelve enseguida puede ser que quitaron el permiso: el otro celular debe saberlo ya.
        val app = applicationContext
        Handler(Looper.getMainLooper()).postDelayed({ if (!conectado.value) { reconectar(app); Envio.ahora(app) } }, 3_000)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) { if (esDeYape(sbn)) { procesar(sbn); despejar() } }

    private fun esDeYape(s: StatusBarNotification) = s.packageName == LectorYape.PAQUETE && s.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
    private fun deYape() = runCatching { activeNotifications }.getOrNull().orEmpty().filter(::esDeYape)

    /**
     * Con 50 avisos de Yape sin borrar (25 en Android 10 y 11), Android rechaza los siguientes y esos pagos nunca llegarían aquí.
     * Se quitan de la barra los más antiguos y se dejan los últimos. Uno que no se pudo guardar ni enviar se queda mientras haya lugar.
     */
    private fun despejar() = deYape().filter { it.isClearable }.sortedByDescending { it.postTime }.drop(DEJAR)
        .forEachIndexed { i, s -> if (procesar(s) || i >= DEJAR) runCatching { cancelNotification(s.key) } }

    /** false = por ahora solo está en la memoria de la app: no hay espacio para guardarlo ni internet para enviarlo. */
    private fun procesar(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        val titulo = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        // El texto largo, el corto y la lista de líneas suelen decir lo mismo. Si uno trae otra cosa, vale el que se entienda.
        val textos = listOf(n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT), n.extras.getCharSequence(Notification.EXTRA_TEXT),
            n.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n")).map { it?.toString() }
        val texto = LectorYape.elegir(titulo, textos)
        if (titulo.isNullOrBlank() && texto.isNullOrBlank()) return true

        val hora = if (n.`when` > 0) n.`when` else sbn.postTime
        // El mismo aviso republicado por Yape conserva clave, hora y texto: así no se cuenta dos veces.
        val id = MessageDigest.getInstance("SHA-256").digest("${sbn.key}|$hora|$titulo|$texto".toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
        val completo = listOfNotNull(titulo, texto).joinToString("\n")
        val l = LectorYape.leer(titulo, texto)
        // Si Yape vuelve a publicar un aviso con otra hora, sigue siendo el mismo pago: el código de seguridad lo delata.
        val antes = vistos.put("${sbn.key}|$completo", hora)
        if (if (l?.codigo != null) Datos.de(this).hayIgual(id, completo, hora) else antes != null && antes != hora && abs(hora - antes) < 5_000) return true
        Envio.agregar(this, when {
            l != null -> Pago(id, Pago.PAGO, l.centimos, l.nombre, l.codigo, hora, completo)
            OCULTO.containsMatchIn(completo) || LectorYape.dudoso(titulo, texto) -> Pago(id, Pago.OCULTO, 0, null, null, hora, completo)
            else -> Pago(id, Pago.IGNORADO, 0, null, null, hora, completo, listo = true)
        })
        return Envio.aSalvo(id)
    }

    companion object {
        private const val DEJAR = 10
        private val vistos = object : LinkedHashMap<String, Long>() { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>) = size > 100 }
        private val OCULTO = Regex("""(?:contenido|notificaci[oó]n)[\w\s]*(?:confidencial|sensible|ocult)|informaci[oó]n[\w\s]*ocult|ocult\w*[\w\s]*informaci[oó]n|sensitive notification""", RegexOption.IGNORE_CASE)
        /** Con el permiso dado, Android debe conectar este servicio; si no lo hace, los avisos no llegan. */
        val conectado = MutableStateFlow(false)
        /**
         * Conectado = con permiso, aunque Android tarde un instante más en anotar que se lo dieron.
         * Recién abierta la app, todavía puede estar conectándolo: eso no es un problema.
         */
        fun lee(c: Context) = conectado.value || (Permiso.dado(c) && SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() < 60_000)

        private var activa: ServicioLectura? = null
        /** Vuelve a mirar la barra de avisos, por si Android dejó de pasarlos sin decirlo. Solo desde el hilo principal. */
        fun repasar(c: Context) {
            val s = activa ?: return
            try { s.activeNotifications.orEmpty().filter(s::esDeYape).forEach(s::procesar); s.despejar() }
            catch (e: SecurityException) { conectado.value = false; activa = null; reconectar(c) } // Android ya no reconoce la lectura
            catch (e: RuntimeException) { } // el sistema está ocupado: se repasa la próxima vez
        }

        /** A veces Android suelta este servicio y no lo vuelve a conectar aunque el permiso siga dado: se le obliga a hacerlo. */
        fun reconectar(c: Context) {
            if (!Permiso.dado(c)) return
            val yo = ComponentName(c, ServicioLectura::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= 34) requestUnbind(yo)
                else {
                    // Cualquier cambio en la app hace que Android revise sus servicios: este componente solo existe para eso.
                    val otro = ComponentName(c, Empujon::class.java); val pm = c.packageManager
                    val activo = pm.getComponentEnabledSetting(otro) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    pm.setComponentEnabledSetting(otro, if (activo) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
                }
            }
            runCatching { requestRebind(yo) }
        }
    }
}

/** No hace nada: se enciende y se apaga para que Android vuelva a conectar la lectura. Ver [ServicioLectura.reconectar]. */
class Empujon : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = Unit }
