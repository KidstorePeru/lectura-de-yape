package pe.pagos

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Cola de salida: cada pago se guarda primero y se reintenta hasta que el servidor lo acepta. */
object Envio {
    private enum class Resultado { ENVIADO, RECHAZADO, SIN_SERVICIO }

    private val hilo = Executors.newSingleThreadScheduledExecutor()
    /** null = sin problemas; si no, el motivo del último fallo. */
    val error = MutableStateFlow<String?>(null)
    private var fallos = 0
    private var reintento: Future<*>? = null
    private var ultimoUso = 0L
    private var ultimoLatido = 0L
    private var ultimoEstado: Pair<String, Boolean>? = null
    private var ultimoReloj = 0L
    /** Solo se usan si el celular se quedó sin espacio: pagos que no se pudieron guardar y enviados que no se pudieron marcar. */
    private val sueltos = ConcurrentHashMap<String, Pago>()
    private val enviados: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Guarda un aviso nuevo y lo envía. Si ya se conocía, no hace nada. */
    fun agregar(c: Context, aviso: Pago) {
        val p = if (aviso.id in enviados) aviso.copy(listo = true) else aviso // se envió cuando no había espacio: solo falta guardarlo
        val nuevo = try { Datos.de(c).agregar(p) } catch (e: SQLiteException) { !p.listo && sueltos.putIfAbsent(p.id, p) == null }
        if (nuevo && !p.listo) ahora(c)
    }

    /** Ya se guardó o ya se envió: su aviso se puede quitar de la barra sin riesgo de perderlo. */
    fun aSalvo(id: String) = !sueltos.containsKey(id) || id in enviados

    /** Envía lo pendiente y la señal de vida. Si algo falla, se reintenta solo. */
    fun ahora(c: Context, forzarLatido: Boolean = false): Future<*> {
        val ctx = c.applicationContext
        // Con la pantalla apagada Android duerme el procesador a media conexión: se le pide que espere.
        val despierto = despertar(ctx, 2 * 60_000)
        return hilo.submit {
            try {
                reintento?.cancel(false)
                runCatching { despedir(ctx) }
                val pagos = runCatching { vaciar(ctx) }.getOrDefault(Resultado.SIN_SERVICIO)
                // Con un error a la vista se envía la señal aunque no toque: si sale bien, el error se borra.
                val latido = if (pagos == Resultado.SIN_SERVICIO) pagos else latido(ctx, forzarLatido || (pagos == Resultado.ENVIADO && error.value != null && Red.hay(ctx)))
                // Lo que el servidor rechaza no se arregla insistiendo: se vuelve a probar con la próxima señal de vida.
                if (pagos == Resultado.SIN_SERVICIO || latido == Resultado.SIN_SERVICIO) reintentar(ctx) else fallos = 0
            } finally { runCatching { despierto.release() } }
        }
    }

    private fun despertar(c: Context, ms: Long) = c.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pagos:envio").apply { acquire(ms) }

    private fun reintentar(c: Context) {
        val seg = Reglas.espera(fallos++)
        if (seg <= 20 && Red.hay(c)) despertar(c, (seg + 2) * 1000) // los primeros reintentos son enseguida: que no se duerma entre uno y otro
        reintento = hilo.schedule({ ahora(c) }, seg, TimeUnit.SECONDS)
        // Si el celular se duerme o Android cierra la app, lo retoma la alarma. Sin red basta con esperar a que vuelva.
        Latido.programar(c, if (Red.hay(c)) 2 else 10)
    }

    private fun vaciar(c: Context): Resultado {
        val k = Cripto.desde(Ajustes(c).codigo) ?: return Resultado.ENVIADO
        val datos = Datos.de(c)
        var total = Resultado.ENVIADO
        for (p in runCatching { datos.pendientes() }.getOrDefault(emptyList()) + sueltos.values) {
            if (p.id in enviados) { anotar(datos, p); continue }
            when (publicar(c, k, p.aJson(), guardar = true)) {
                Resultado.ENVIADO -> anotar(datos, p)
                Resultado.RECHAZADO -> total = Resultado.RECHAZADO // Es solo ese mensaje: no debe frenar a los demás.
                Resultado.SIN_SERVICIO -> return Resultado.SIN_SERVICIO
            }
        }
        return total
    }

    /** Guarda que [p] ya se envió. Si no hay espacio se recuerda, para no enviarlo otra vez, y se guarda en la próxima vuelta. */
    private fun anotar(datos: Datos, p: Pago) {
        runCatching { if (sueltos.containsKey(p.id)) datos.agregar(p.copy(listo = true)) else datos.marcar(p.id, true) }
            .onSuccess { sueltos -= p.id; enviados -= p.id }.onFailure { enviados += p.id }
    }

    /** Los celulares vinculados con un código que se reemplazó deben saber que ya no recibirán nada. */
    private fun despedir(c: Context) {
        val a = Ajustes(c)
        for (viejo in a.anteriores) {
            val k = Cripto.desde(viejo)
            val j = JSONObject().put("tipo", Pago.LATIDO).put("hora", System.currentTimeMillis()).put("permiso", false).put("vinculado", false)
            if (k == null || publicar(c, k, j.toString(), guardar = false) != Resultado.SIN_SERVICIO) a.anteriores -= viejo
        }
    }

    /** Le dice al monitor que este celular sigue vivo y si puede leer los avisos. */
    private fun latido(c: Context, forzar: Boolean): Resultado {
        val k = Cripto.desde(Ajustes(c).codigo) ?: return Resultado.ENVIADO
        // A veces Android suelta la lectura y la retoma al instante: se le da tiempo antes de alarmar al otro celular.
        if (!ServicioLectura.lee(c) && Permiso.dado(c) && ultimoEstado?.second != false) Thread.sleep(3_000)
        val t = SystemClock.elapsedRealtime(); val lee = ServicioLectura.lee(c)
        // Si cambió el permiso, el código o la hora del celular se avisa de inmediato; si no, como mucho cada 5 minutos.
        val estado = k.canal to lee; val reloj = System.currentTimeMillis() - t
        if (!forzar && estado == ultimoEstado && abs(reloj - ultimoReloj) < 60_000 && t - ultimoLatido < 5 * 60_000) return Resultado.ENVIADO
        val bateria = c.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val j = JSONObject().put("tipo", Pago.LATIDO).put("hora", System.currentTimeMillis()).put("bateria", bateria).put("permiso", lee)
        return publicar(c, k, j.toString(), guardar = false).also { if (it == Resultado.ENVIADO) { ultimoLatido = t; ultimoEstado = estado; ultimoReloj = reloj } }
    }

    private fun publicar(c: Context, k: Cripto, json: String, guardar: Boolean): Resultado {
        // Una conexión que pasó un rato sin uso puede estar muerta sin que se note, y haría esperar 15 s: se abre otra.
        val t = SystemClock.elapsedRealtime()
        if (t - ultimoUso > 30_000) Red.http.connectionPool.evictAll()
        ultimoUso = t
        val r = Request.Builder().url("${k.servidor}/${k.canal}")
            .apply { if (!guardar) header("Cache", "no") }
            .post(k.cifrar(json).toRequestBody()).build()
        return try {
            Red.http.newCall(r).execute().use {
                Reloj.ajustar(it)
                error.value = when {
                    it.isSuccessful -> null
                    it.code == 429 -> "Demasiados envíos seguidos. Se reintenta solo."
                    else -> "El servidor respondió con error ${it.code}. Se reintenta solo."
                }
                when { it.isSuccessful -> Resultado.ENVIADO; it.code == 400 || it.code == 413 -> Resultado.RECHAZADO; else -> Resultado.SIN_SERVICIO }
            }
        } catch (e: IOException) { error.value = if (Red.hay(c)) "No se pudo conectar con el servidor. Se reintenta solo." else SIN_RED; Resultado.SIN_SERVICIO }
    }

    fun sinRed() { error.value = SIN_RED }
    private const val SIN_RED = "Sin conexión a internet. Se envía al volver."
}

object Permiso {
    fun dado(c: Context) = c.packageName in NotificationManagerCompat.getEnabledListenerPackages(c)
}

/** Cada 20 min, al encender el celular, si le cambian la hora y cuando quedó algo por enviar: avisa que sigue vivo y vacía la cola. */
class Latido : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        programar(c)
        ServicioLectura.repasar(c)
        // Android puede congelar la app apenas termina este aviso: se le da tiempo a la red.
        val espera = goAsync(); val envio = Envio.ahora(c)
        Thread {
            runCatching { envio.get(6, TimeUnit.SECONDS) }
            if (!ServicioLectura.conectado.value) { Thread.sleep(2_500); if (!ServicioLectura.conectado.value) ServicioLectura.reconectar(c) }
            espera.finish()
        }.start()
    }
    companion object {
        fun programar(c: Context, minutos: Int = 20) {
            val pi = PendingIntent.getBroadcast(c, 1, Intent(c, Latido::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            c.getSystemService(AlarmManager::class.java)
                .setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + minutos * 60_000L, pi)
        }
    }
}
