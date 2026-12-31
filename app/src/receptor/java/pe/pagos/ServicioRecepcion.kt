package pe.pagos

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Mantiene abierta la conexión con el servidor y anuncia cada pago. Todo corre en el hilo principal salvo la red. */
class ServicioRecepcion : Service() {
    private val hilo = Handler(Looper.getMainLooper())
    private lateinit var ajustes: Ajustes
    private lateinit var voz: Voz
    private lateinit var avisos: NotificationManager
    private var candado: PowerManager.WakeLock? = null
    private var dejarRed: (() -> Unit)? = null
    private var socket: Call? = null
    private val flujo = Red.http.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private var ultimoContacto = 0L
    private var inicioConexion = 0L
    private var codigoActivo: String? = null
    private var cripto: Cripto? = null
    private var intentos = 0
    private var avisoLector = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ajustes = Ajustes(this); voz = Voz(this)
        avisos = getSystemService(NotificationManager::class.java)
        avisos.createNotificationChannel(NotificationChannel(SERVICIO, "Conexión activa", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        avisos.createNotificationChannel(NotificationChannel(PAGOS, "Pagos recibidos", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(true); vibrationPattern = longArrayOf(0, 250, 120, 250)
        })
        avisos.createNotificationChannel(NotificationChannel(PROBLEMAS, "Problemas de conexión", NotificationManager.IMPORTANCE_HIGH))
        candado = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pagos:conexion").apply { setReferenceCounted(false); acquire() }
        dejarRed = Red.alVolver(this) { 
            // También al pasar de WiFi a datos: la conexión anterior quedó muerta aunque aún no lo parezca.
            hilo.post { if (conexion.value != Conexion.CONECTADO || System.currentTimeMillis() - inicioConexion > 3_000) { intentos = 0; conectar() } }
         }
        hilo.postDelayed(vigilar, 60_000)
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        ServiceCompat.startForeground(this, 1, fija(), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        if (Cripto.desde(ajustes.codigo) == null) { stopSelf(); return START_NOT_STICKY }
        if (i?.action == PROBAR_VOZ) voz.decir("Yape recibido. 25 soles con 50 céntimos, de Juan Pérez.")
        if (ajustes.codigo != codigoActivo || (socket == null && conexion.value != Conexion.CONECTANDO)) { intentos = 0; conectar() }
        return START_STICKY
    }

    private val reconectar = Runnable { conectar() }

    private fun conectar() {
        hilo.removeCallbacks(reconectar)
        socket?.cancel(); socket = null
        val codigo = ajustes.codigo
        val k = Cripto.desde(codigo) ?: return
        if (codigoActivo != codigo) { codigoActivo = codigo; avisoLector = false; conectadoDesde = 0; conexion.value = Conexion.CONECTANDO }
        cripto = k
        if (conexion.value != Conexion.CONECTADO) cambiar(Conexion.CONECTANDO)
        // Pide también lo que llegó mientras no había conexión (el servidor lo guarda 7 días). Los repetidos se descartan por id.
        val desde = ajustes.ultimoMensaje.let { if (it == 0L) "all" else (it - 120).toString() }
        val llamada = flujo.newCall(Request.Builder().url("${k.servidor}/${k.canal}/flujo?since=$desde").build())
        socket = llamada
        llamada.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = caida(call, false)
            override fun onResponse(call: Call, response: Response) {
                var limpio = false
                runCatching {
                    response.use {
                        if (!it.isSuccessful) return@use
                        si(call) { conectado() }
                        // El servidor manda una línea vacía cada 20 s para saber que la conexión sigue viva.
                        val lineas = it.body!!.source()
                        while (true) {
                            val l = lineas.readUtf8Line() ?: break
                            si(call) { ultimoContacto = System.currentTimeMillis(); if (l.isNotEmpty()) recibir(l) }
                        }
                        limpio = true
                    }
                }
                caida(call, limpio)
            }
        })
    }

    private fun conectado() {
        val t = System.currentTimeMillis()
        // Las reconexiones breves no cuentan: si no, nunca se detectaría que el otro celular está callado.
        if (conectadoDesde == 0L || t - ultimoContacto > 5 * 60_000) conectadoDesde = t
        ultimoContacto = t; inicioConexion = t; cambiar(Conexion.CONECTADO)
    }

    /** Ignora lo que venga de una conexión que ya fue reemplazada. */
    private fun si(c: Call, hacer: () -> Unit) { hilo.post { if (c === socket) hacer() } }

    private fun caida(c: Call, limpio: Boolean) = si(c) {
        socket = null
        if (System.currentTimeMillis() - inicioConexion > 30_000 && conexion.value == Conexion.CONECTADO) intentos = 0
        // Los servidores cierran cada tanto las conexiones largas: se retoma al instante, sin alarmar.
        if (limpio && intentos == 0) { intentos++; conectar(); return@si }
        cambiar(Conexion.SIN_CONEXION)
        val espera = longArrayOf(1, 2, 5, 10, 20, 30)[intentos.coerceAtMost(5)]; intentos++
        hilo.removeCallbacks(reconectar); hilo.postDelayed(reconectar, espera * 1000)
    }

    private fun recibir(texto: String) {
        val m = runCatching { JSONObject(texto) }.getOrNull() ?: return
        if (m.optString("event") != "message") return
        val claro = cripto?.descifrar(m.optString("message")) ?: return
        val o = runCatching { JSONObject(claro) }.getOrNull() ?: return
        val enviado = m.optLong("time")
        if (enviado * 1000 > ajustes.ultimoLatido) ajustes.ultimoLatido = enviado * 1000
        if (o.optString("tipo") == Pago.LATIDO) {
            ajustes.bateriaLector = o.optInt("bateria", -1); ajustes.permisoLector = o.optBoolean("permiso", true)
        } else {
            val p = runCatching { Pago.deJson(o) }.getOrNull() ?: return
            // Primero se guarda y después se avanza el marcador: si algo falla, el pago se vuelve a pedir.
            val nuevo = Datos.de(this).agregar(p)
            if (enviado > ajustes.ultimoMensaje) ajustes.ultimoMensaje = enviado
            if (nuevo) anunciar(p)
        }
        if (avisoLector) { avisoLector = false; avisos.cancel(3) }
        Datos.avisar()
    }

    private fun anunciar(p: Pago) {
        val atrasado = System.currentTimeMillis() - p.hora > 10 * 60_000
        val titulo = when (p.tipo) {
            Pago.PRUEBA -> "Aviso de prueba"; Pago.OCULTO -> "Yape sin leer: revisa la app de Yape"
            else -> "${Formato.soles(p.centimos)} · ${p.nombre ?: "Sin nombre"}"
        }
        val detalle = listOfNotNull(p.codigo?.let { "Código $it" }, Fecha.hora(p.hora), if (atrasado) "Llegó con retraso" else null).joinToString(" · ")
        avisos.notify(p.id, 2, NotificationCompat.Builder(this, PAGOS).setSmallIcon(R.drawable.aviso).setColor(0xFF4B1C71.toInt())
            .setContentTitle(titulo).setContentText(detalle).setWhen(p.hora).setShowWhen(true).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_MESSAGE).setContentIntent(abrir()).build())
        if (atrasado) return // Leer en voz alta un pago viejo confundiría con uno que acaba de llegar.
        val frase = if (ajustes.voz) Formato.frase(p, ajustes.decirNombre, ajustes.decirCodigo) else null
        voz.decir(frase)
        if (ajustes.voz && ajustes.repetir) voz.decir(frase)
    }

    /** Si el celular con Yape deja de dar señales, hay que saberlo: el silencio no significa "no hay pagos". */
    private val vigilar = object : Runnable {
        override fun run() {
            if (!avisoLector && lectorCallado(ajustes)) {
                avisoLector = true
                avisos.notify(3, NotificationCompat.Builder(this@ServicioRecepcion, PROBLEMAS).setSmallIcon(R.drawable.aviso)
                    .setContentTitle("Revisa el celular con Yape").setContentText("Hace más de una hora que no da señales. Podrían no estar llegando los pagos.")
                    .setStyle(NotificationCompat.BigTextStyle()).setContentIntent(abrir()).setAutoCancel(true).build())
            }
            hilo.postDelayed(this, 60_000)
        }
    }

    private fun cambiar(e: Conexion) { conexion.value = e; if (codigoActivo != null) avisos.notify(1, fija()) }

    private fun abrir() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)

    private fun fija(): Notification = NotificationCompat.Builder(this, SERVICIO).setSmallIcon(R.drawable.aviso).setOngoing(true).setShowWhen(false)
        .setContentTitle(when (conexion.value) { Conexion.CONECTADO -> "Esperando pagos"; Conexion.CONECTANDO -> "Conectando…"; else -> "Sin conexión. Reintentando…" })
        .setContentIntent(abrir()).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()

    override fun onDestroy() {
        hilo.removeCallbacksAndMessages(null); dejarRed?.invoke(); socket?.cancel(); socket = null
        voz.cerrar(); candado?.release(); conexion.value = Conexion.SIN_CONEXION
        super.onDestroy()
    }

    enum class Conexion { SIN_CONEXION, CONECTANDO, CONECTADO }

    companion object {
        private const val SERVICIO = "servicio"; private const val PAGOS = "pagos"; private const val PROBLEMAS = "problemas"
        private const val PROBAR_VOZ = "probarVoz"
        val conexion = MutableStateFlow(Conexion.SIN_CONEXION)
        @Volatile var conectadoDesde = 0L; private set

        fun lectorCallado(a: Ajustes): Boolean = conexion.value == Conexion.CONECTADO &&
            System.currentTimeMillis() - maxOf(a.ultimoLatido, conectadoDesde) > 75 * 60_000

        fun iniciar(c: Context, probarVoz: Boolean = false) {
            if (Cripto.desde(Ajustes(c).codigo) == null) return
            runCatching { c.startForegroundService(Intent(c, ServicioRecepcion::class.java).setAction(if (probarVoz) PROBAR_VOZ else null)) }
        }
        fun detener(c: Context) { c.stopService(Intent(c, ServicioRecepcion::class.java)) }
    }
}

class Arranque : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = ServicioRecepcion.iniciar(c)
}
