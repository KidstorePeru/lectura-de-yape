package pe.pagos

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.security.MessageDigest

/** Recibe de Android los avisos y mira únicamente los de Yape. */
class ServicioLectura : NotificationListenerService() {
    private var dejarRed: (() -> Unit)? = null

    override fun onListenerConnected() {
        // Recupera avisos que llegaron mientras el servicio estaba apagado.
        runCatching { activeNotifications }.getOrNull()?.forEach(::procesar)
        if (dejarRed == null) dejarRed = Red.alVolver(this) { Envio.ahora(this) }
        Latido.programar(this)
        Envio.latido(this)
    }

    override fun onListenerDisconnected() {
        dejarRed?.invoke(); dejarRed = null
        requestRebind(ComponentName(this, ServicioLectura::class.java))
    }

    override fun onDestroy() { dejarRed?.invoke(); dejarRed = null; super.onDestroy() }

    override fun onNotificationPosted(sbn: StatusBarNotification) = procesar(sbn)

    private fun procesar(sbn: StatusBarNotification) {
        if (sbn.packageName != LectorYape.PAQUETE) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val titulo = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val texto = (n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: n.extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        if (titulo.isNullOrBlank() && texto.isNullOrBlank()) return

        val hora = if (n.`when` > 0) n.`when` else sbn.postTime
        // El mismo aviso republicado por Yape conserva clave, hora y texto: así no se cuenta dos veces.
        val id = MessageDigest.getInstance("SHA-256").digest("${sbn.key}|$hora|$titulo|$texto".toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
        val completo = listOfNotNull(titulo, texto).joinToString("\n")
        val l = LectorYape.leer(titulo, texto)
        val pago = when {
            l != null -> Pago(id, Pago.PAGO, l.centimos, l.nombre, l.codigo, hora, completo)
            OCULTO.containsMatchIn(completo) -> Pago(id, Pago.OCULTO, 0, null, null, hora, completo)
            else -> Pago(id, Pago.IGNORADO, 0, null, null, hora, completo, listo = true)
        }
        if (Datos.de(this).agregar(pago) && pago.tipo != Pago.IGNORADO) Envio.ahora(this)
    }

    private companion object {
        val OCULTO = Regex("""(?:contenido|notificaci[oó]n|informaci[oó]n)[\w\s]*(?:confidencial|sensible|ocult)|sensitive notification""", RegexOption.IGNORE_CASE)
    }
}
