package pe.pagos

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.sqlite.SQLiteException
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Mantiene abierta la conexión con el servidor y anuncia cada pago. Todo corre en el hilo principal salvo la red. */
class ServicioRecepcion : Service() {
    private val hilo = Handler(Looper.getMainLooper())
    private lateinit var ajustes: Ajustes
    private lateinit var avisos: NotificationManager
    private var candado: PowerManager.WakeLock? = null
    private var dejarRed: (() -> Unit)? = null
    private var socket: Call? = null
    private val flujo = Red.http.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).build()
    private var codigoActivo: String? = null
    private var cripto: Cripto? = null
    private var intentos = 0
    /** Las esperas se miden con el tiempo de encendido: no cambia si corrigen la hora del celular. */
    private var inicioIntento = 0L
    private var ultimoContacto = 0L
    /** Primera carga después de vincular: se pide todo lo que el servidor guarda. */
    private var historial = false
    /** Solo si el celular se quedó sin espacio: pagos ya anunciados que no se pudieron guardar. */
    private val sueltos = HashSet<String>()
    private var sinGuardar = false
    private var tarde = 0
    private var sumaTarde = 0L
    private var tardeSinDecir = 0

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ajustes = Ajustes(this); Voz.de(this).preparar()
        avisos = getSystemService(NotificationManager::class.java)
        avisos.createNotificationChannel(NotificationChannel(SERVICIO, "Conexión activa", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        avisos.createNotificationChannel(NotificationChannel(PAGOS, "Pagos recibidos", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(true); vibrationPattern = longArrayOf(0, 250, 120, 250)
        })
        avisos.createNotificationChannel(NotificationChannel(PROBLEMAS, "Problemas de conexión", NotificationManager.IMPORTANCE_HIGH))
        avisos.cancel(ID_PROBLEMA)
        candado = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pagos:conexion").apply { setReferenceCounted(false); acquire() }
        dejarRed = Red.vigilar(this, alPerder = { hilo.post { socket?.cancel() } }) { nueva ->
            // Al pasar de WiFi a datos la conexión anterior quedó muerta aunque todavía no lo parezca.
            hilo.post { if ((nueva || abiertaDesde == 0L) && (socket == null || SystemClock.elapsedRealtime() - inicioIntento > 2_000)) { intentos = 0; conectar() } }
        }
        hilo.postDelayed(vigilar, 60_000)
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        // Android puede negarse si la app no tiene permiso de seguir en segundo plano: se sigue igual y Arranque lo vuelve a intentar.
        runCatching { ServiceCompat.startForeground(this, ID_FIJA, fija(), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0) }
        avisos.cancel(DETENIDO, ID_PROBLEMA)
        if (Cripto.desde(ajustes.codigo) == null) { stopSelf(); return START_NOT_STICKY }
        Arranque.programar(this)
        if (ajustes.codigo != codigoActivo || conexion.value == Conexion.SIN_CONEXION) { intentos = 0; conectar() }
        return START_STICKY
    }

    private val reconectar = Runnable { conectar() }
    private val repasar = Runnable { revisar() }
    private val notarlo = Runnable { if (abiertaDesde == 0L && conexion.value == Conexion.CONECTADO) cambiar(Conexion.CONECTANDO) }

    private fun conectar() {
        hilo.removeCallbacks(reconectar)
        socket?.cancel(); socket = null; abiertaDesde = 0
        val codigo = ajustes.codigo
        val k = Cripto.desde(codigo) ?: return
        if (codigoActivo != codigo) { codigoActivo = codigo; conectadoDesde = 0; senalFiable = false; cambiar(Conexion.CONECTANDO) }
        cripto = k; inicioIntento = SystemClock.elapsedRealtime()
        // Si venía bien, los cambios de conexión de un instante no se muestran.
        if (conexion.value == Conexion.CONECTADO) hilo.postDelayed(notarlo, 4_000) else cambiar(Conexion.CONECTANDO)
        // Pide también lo que llegó mientras no había conexión (el servidor lo guarda 7 días). Los repetidos se descartan por id.
        historial = ajustes.ultimoMensaje == 0L
        val desde = if (historial) "all" else (ajustes.ultimoMensaje - 120).toString()
        val llamada = flujo.newCall(Request.Builder().url("${k.servidor}/${k.canal}/flujo?latido=1&since=$desde").build())
        socket = llamada
        llamada.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = caida(call)
            override fun onResponse(call: Call, response: Response) {
                runCatching {
                    response.use {
                        if (!it.isSuccessful) return@use
                        Reloj.ajustar(it)
                        si(call) { conectado() }
                        // El servidor manda una línea vacía cada 20 s para saber que la conexión sigue viva.
                        val lineas = it.body!!.source(); val llegadas = ConcurrentLinkedQueue<String>()
                        while (true) {
                            llegadas += lineas.readUtf8Line() ?: break
                            // Tras un corte largo pueden venir cientos: se atienden juntos todos los que ya llegaron.
                            si(call) { if (llegadas.isNotEmpty()) recibir(generateSequence(llegadas::poll).toList()) }
                        }
                    }
                }
                caida(call)
            }
        })
    }

    private fun conectado() {
        val t = SystemClock.elapsedRealtime()
        // Las reconexiones breves no cuentan: si no, nunca se detectaría que el otro celular está callado.
        if (conectadoDesde == 0L || t - ultimoContacto > 5 * 60_000) conectadoDesde = Reloj.ahora()
        if (historial && ajustes.vinculadoEn == 0L) ajustes.vinculadoEn = Reloj.ahora()
        ultimoContacto = t; abiertaDesde = t; cambiar(Conexion.CONECTADO)
        hilo.removeCallbacks(repasar); hilo.postDelayed(repasar, ASIENTO + 1_000)
    }

    /** Ignora lo que venga de una conexión que ya fue reemplazada. */
    private fun si(c: Call, hacer: () -> Unit) { hilo.post { if (c === socket) hacer() } }

    private fun caida(c: Call) = si(c) {
        socket = null
        // El servidor renueva cada conexión a los 14 min y las redes cortan cada tanto. Si venía bien, se retoma al instante y sin alarmar.
        if (abiertaDesde != 0L && SystemClock.elapsedRealtime() - abiertaDesde > 5_000 && Red.hay(this)) { intentos = 0; conectar(); return@si }
        abiertaDesde = 0; cambiar(Conexion.SIN_CONEXION)
        hilo.removeCallbacks(reconectar); hilo.postDelayed(reconectar, longArrayOf(1, 2, 5, 10, 20, 30)[intentos.coerceAtMost(5)] * 1000); intentos++
    }

    private fun recibir(lineas: List<String>) {
        ultimoContacto = SystemClock.elapsedRealtime()
        val k = cripto ?: return
        val pagos = mutableListOf<Pago>(); val llego = HashMap<String, Long>(); var ultimo = ajustes.ultimoMensaje; var senal = 0L
        for (l in lineas) {
            val m = json(l) ?: continue
            if (m.optString("event") != "message") continue
            val o = k.descifrar(m.optString("message"))?.let(::json) ?: continue
            val enviado = m.optLong("time"); senal = maxOf(senal, enviado * 1000)
            if (o.optString("tipo") == Pago.LATIDO) {
                senalFiable = true
                if (enviado < ajustes.latidoEn) continue
                ajustes.latidoEn = enviado
                ajustes.bateriaLector = o.optInt("bateria", -1); ajustes.permisoLector = o.optBoolean("permiso", true)
                ajustes.desfaseLector = Reglas.desfase(o.optLong("hora", enviado * 1000), enviado * 1000)
                ajustes.vinculado = o.optBoolean("vinculado", true)
            } else {
                val p = runCatching { Pago.deJson(o) }.getOrNull() ?: continue
                pagos += p; llego[p.id] = enviado * 1000; ultimo = maxOf(ultimo, enviado)
                if (p.tipo == Pago.PAGO && enviado > ajustes.pagoEn) ajustes.pagoEn = enviado
            }
        }
        if (senal == 0L) return
        if (senal > ajustes.ultimoLatido) ajustes.ultimoLatido = senal
        // Primero se guarda y después se avanza el marcador: si algo falla, el pago se vuelve a pedir.
        val datos = Datos.de(this)
        val nuevos = try {
            val l = datos.agregar(pagos)
            // Ya hay espacio: el marcador se queda donde estaba y se vuelven a pedir los que no se pudieron guardar.
            if (sinGuardar) { sinGuardar = false; hilo.post { conectar() } } else ajustes.ultimoMensaje = ultimo
            l.filter { it.id !in sueltos }
        } catch (e: SQLiteException) { sinGuardar = true; pagos.filter { !datos.tiene(it.id) && sueltos.add(it.id) } }
        // Lo que el servidor ya tenía al vincular es historial: se guarda sin avisar. Lo que llegó después se avisa siempre.
        val (viejos, recientes) = nuevos.filter { llego.getValue(it.id) >= ajustes.vinculadoEn - 2_000 }.sortedBy(Pago::hora).partition { Reglas.atrasado(edad(it, llego.getValue(it.id))) }
        avisarTarde(viejos.filter { it.tipo != Pago.PRUEBA })
        recientes.forEach { anunciar(it, llego.getValue(it.id)) }
        revisar()
        Datos.avisar()
    }
    private fun json(t: String) = runCatching { JSONObject(t) }.getOrNull()

    private fun edad(p: Pago, llego: Long) = Reglas.edad(p.hora, llego, Reloj.ahora(), ajustes.desfaseLector)

    private fun anunciar(p: Pago, llego: Long) {
        mostrar(p.id, titulo(p), if (p.tipo == Pago.OCULTO) p.texto else listOfNotNull(p.codigo?.let { "Código $it" }, Fecha.hora(p.hora)).joinToString(" · "), p.hora)
        val voz = Voz.de(this)
        // Aunque cumpla los 10 minutos esperando su turno, se lee: la frase dice cuánto se atrasó.
        val frase = { if (ajustes.voz) Formato.frase(p, ajustes.decirNombre, ajustes.decirCodigo, edad(p, llego)) else null }
        voz.decir(frase)
        // La repetición se omite si ya espera otro pago: si no, en hora punta los avisos se irían atrasando.
        if (ajustes.voz && ajustes.repetir) voz.decir { if (ajustes.voz && !voz.hayMas) frase() else Voz.NADA }
    }

    /** Los que llegan tarde (no había internet) van en un solo aviso, sin leer cada uno en voz alta. */
    private fun avisarTarde(l: List<Pago>) {
        if (l.isEmpty()) return
        if (avisos.activeNotifications.none { it.tag == TARDE }) { tarde = 0; sumaTarde = 0 }
        tarde += l.size; sumaTarde += l.filter { it.tipo == Pago.PAGO }.sumOf { it.centimos }
        tardeSinDecir += l.size
        ajustes.tardeDesde = minOf(l.minOf { it.hora }, ajustes.tardeDesde.takeIf { it > 0 } ?: Long.MAX_VALUE)
        if (tardeSinDecir == l.size) Voz.de(this).decir {
            val n = tardeSinDecir; tardeSinDecir = 0
            if (!ajustes.voz) null else if (n == 1) "Un pago llegó con retraso. Míralo en la lista." else "$n pagos llegaron con retraso. Míralos en la lista."
        }
        if (tarde == 1) mostrar(TARDE, titulo(l[0]), "Llegó con retraso · ${Fecha.hora(l[0].hora)}", l[0].hora)
        else mostrar(TARDE, "$tarde pagos llegaron con retraso", "${Formato.soles(sumaTarde)} en total. Míralos en la lista.", Reloj.ahora())
    }

    private fun titulo(p: Pago) = when (p.tipo) {
        Pago.PRUEBA -> "Aviso de prueba"; Pago.OCULTO -> "No se pudo leer: revisa la app de Yape"
        else -> "${Formato.soles(p.centimos)} · ${p.nombre ?: "Sin nombre"}"
    }

    private fun mostrar(tag: String, titulo: String, detalle: String, hora: Long) {
        // Con 50 avisos sin abrir (25 en Android 10 y 11), Android deja de mostrar los nuevos: se quedan solo los últimos.
        avisos.activeNotifications.filter { it.id == ID_PAGO && it.tag != tag }.sortedBy { it.postTime }.dropLast(9).forEach { avisos.cancel(it.tag, ID_PAGO) }
        avisos.notify(tag, ID_PAGO, NotificationCompat.Builder(this, PAGOS).setSmallIcon(R.drawable.aviso).setColor(0xFF4B1C71.toInt())
            .setContentTitle(titulo).setContentText(detalle).setStyle(NotificationCompat.BigTextStyle().bigText(detalle)).setWhen(hora).setShowWhen(true).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_MESSAGE).setContentIntent(abrir()).build())
    }

    private val vigilar = object : Runnable { override fun run() { if (sinGuardar && !sinEspacio(this@ServicioRecepcion)) conectar(); revisar(); hilo.postDelayed(this, 60_000) } }

    /** Si algo impide enterarse de los pagos hay que avisarlo: el silencio no significa "no hay pagos". */
    private fun revisar() {
        val t = SystemClock.elapsedRealtime()
        // Recién conectado, la última señal del otro celular todavía puede venir en camino: mientras tanto vale lo que ya se sabía.
        // Si no, la misma alerta volvería a sonar en cada reconexión, toda la noche.
        val firme = abiertaDesde != 0L && t - abiertaDesde > ASIENTO && t - ultimoContacto < 60_000
        val senal = if (senalFiable) ajustes.ultimoLatido else maxOf(ajustes.ultimoLatido, conectadoDesde)
        val callado = if (firme) Reloj.ahora() - senal > 75 * 60_000 else problema.value == CALLADO
        val p = when {
            sinConexionDesde != 0L && t - sinConexionDesde > 5 * 60_000 -> "Este celular no logra conectarse hace más de 5 minutos. Revisa su internet; si otras apps sí funcionan, el problema es del servidor. Los pagos aparecerán al volver."
            !ajustes.vinculado -> "En Pagos Lector crearon un código nuevo. Para seguir recibiendo pagos, ve a Ajustes y toca \"Vincular otro celular\"."
            ajustes.sinPermiso -> "El celular con Yape no puede leer los avisos. Abre Pagos Lector en ese celular y activa el permiso."
            callado -> CALLADO
            sinEspacio(this, yaAvisado = problema.value == SIN_ESPACIO) -> SIN_ESPACIO
            abs(ajustes.desfaseLector) > 5 * 60_000 -> "La fecha o la hora del celular con Yape está mal. Corrígela en los ajustes de ese celular."
            else -> null
        }
        if (p == null && (firme || problema.value != null) && ajustes.avisado != null) ajustes.avisado = null
        if (p == problema.value) return
        problema.value = p; avisos.notify(ID_FIJA, fija())
        // Suena también si un problema cambió por otro. No se quita antes de ponerlo: Android podría borrar el nuevo.
        if (p == null) return avisos.cancel(ID_PROBLEMA)
        // Si Android reinicia la app, lo que ya sonó no vuelve a sonar. Al encender el celular, o medio día después, sí.
        val marca = "${Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0)} $p"
        val yaSono = marca == ajustes.avisado && t - ajustes.avisadoEn < 12 * 3_600_000
        avisos.notify(ID_PROBLEMA, aviso(this, "Podrían no estar llegando los pagos", p).setSilent(yaSono).build())
        if (!yaSono) { ajustes.avisado = marca; ajustes.avisadoEn = t }
    }

    private fun cambiar(e: Conexion) {
        if (e == Conexion.CONECTADO) sinConexionDesde = 0 else if (sinConexionDesde == 0L) sinConexionDesde = SystemClock.elapsedRealtime()
        if (conexion.value == e) return
        conexion.value = e; avisos.notify(ID_FIJA, fija())
        if (e == Conexion.CONECTADO) revisar()
    }

    private fun abrir() = abrir(this)

    private fun fija(): Notification = NotificationCompat.Builder(this, SERVICIO).setSmallIcon(R.drawable.aviso).setOngoing(true).setShowWhen(false)
        .setContentTitle(when (conexion.value) { Conexion.CONECTADO -> if (problema.value == null) "Esperando pagos" else "Hay algo que revisar"; Conexion.CONECTANDO -> "Conectando…"; else -> "Sin conexión. Reintentando…" })
        .setContentText(problema.value).setContentIntent(abrir()).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()

    override fun onDestroy() {
        hilo.removeCallbacksAndMessages(null); dejarRed?.invoke(); socket?.cancel(); socket = null
        Voz.de(this).callar(); candado?.release(); avisos.cancel(ID_PROBLEMA); avisos.cancel(ID_FIJA)
        conexion.value = Conexion.SIN_CONEXION; problema.value = null; abiertaDesde = 0; sinConexionDesde = 0
        super.onDestroy()
    }

    enum class Conexion { SIN_CONEXION, CONECTANDO, CONECTADO }

    companion object {
        private const val SERVICIO = "servicio"; private const val PAGOS = "pagos"; private const val PROBLEMAS = "problemas"
        private const val ID_FIJA = 1; private const val ID_PAGO = 2; private const val ID_PROBLEMA = 3
        private const val TARDE = "tarde"; private const val DETENIDO = "detenido"
        private const val ASIENTO = 10_000L
        private const val CALLADO = "El celular con Yape no da señales hace más de una hora. Revisa que esté encendido y con internet. Si ahí reinstalaste Pagos Lector, vuelve a vincular."
        private const val SIN_ESPACIO = "A este celular casi no le queda espacio: los pagos suenan, pero podrían no guardarse. Borra fotos, videos o apps que no uses."
        val conexion = MutableStateFlow(Conexion.SIN_CONEXION)
        /** Lo que puede impedir enterarse de un pago, en palabras simples; null = todo bien. */
        val problema = MutableStateFlow<String?>(null)
        private var conectadoDesde = 0L
        private var abiertaDesde = 0L
        private var sinConexionDesde = 0L
        /** El servidor ya mandó la última señal de vida del otro celular: se puede confiar en su hora aunque sea antigua. */
        private var senalFiable = false

        private fun abrir(c: Context) = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        private fun aviso(c: Context, titulo: String, t: String) = NotificationCompat.Builder(c, PROBLEMAS).setSmallIcon(R.drawable.aviso).setContentTitle(titulo).setContentText(t)
            .setStyle(NotificationCompat.BigTextStyle().bigText(t)).setContentIntent(abrir(c)).setAutoCancel(true)

        /** false si Android no dejó abrirlo. */
        fun iniciar(c: Context) = Cripto.desde(Ajustes(c).codigo) == null || runCatching { c.startForegroundService(Intent(c, ServicioRecepcion::class.java)) }.isSuccess
        fun avisarDetenido(c: Context) = c.getSystemService(NotificationManager::class.java).run {
            cancel(ID_FIJA); cancel(ID_PROBLEMA) // si Android cerró la app, el "Esperando pagos" pudo quedarse ahí
            // Con etiqueta propia: si solo reemplazara a otra alerta, entraría sin sonido.
            notify(DETENIDO, ID_PROBLEMA, aviso(c, "Pagos Monitor está detenido", "Toca aquí para abrirlo y volver a recibir los pagos.").setOnlyAlertOnce(true).build())
        }
        /** Se pueden ver los avisos de pago: ni la app ni esa categoría están silenciadas por el dueño del celular. */
        fun puedeAvisar(c: Context) = NotificationManagerCompat.from(c).areNotificationsEnabled() &&
            c.getSystemService(NotificationManager::class.java).getNotificationChannel(PAGOS)?.importance != NotificationManager.IMPORTANCE_NONE
        fun detener(c: Context) { c.stopService(Intent(c, ServicioRecepcion::class.java)) }

        /** Al abrir la app ya se ven en la lista. */
        fun quitarAvisos(c: Context) = c.getSystemService(NotificationManager::class.java)
            .run { activeNotifications.filter { it.id == ID_PAGO }.forEach { cancel(it.tag, ID_PAGO) } }
    }
}

/** Al encender el celular, al actualizar la app y cada 15 minutos: si Android cerró el servicio, lo vuelve a abrir. */
class Arranque : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (Cripto.desde(Ajustes(c).codigo) == null) return
        programar(c)
        if (!ServicioRecepcion.iniciar(c)) ServicioRecepcion.avisarDetenido(c)
    }
    companion object {
        fun programar(c: Context) {
            val pi = PendingIntent.getBroadcast(c, 1, Intent(c, Arranque::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 15 * 60_000, pi)
        }
    }
}
