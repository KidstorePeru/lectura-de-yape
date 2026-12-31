package pe.pagos

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Cola de salida: cada pago se guarda primero y se reintenta hasta que el servidor lo acepta. */
object Envio {
    private val hilo = Executors.newSingleThreadExecutor()
    /** null = sin problemas; si no, el motivo del último fallo. */
    val error = MutableStateFlow<String?>(null)

    fun ahora(c: Context) {
        val ctx = c.applicationContext
        hilo.execute { if (!vaciar(ctx)) programar(ctx) }
    }

    private fun programar(c: Context) = WorkManager.getInstance(c).enqueueUniqueWork("envio", ExistingWorkPolicy.KEEP,
        OneTimeWorkRequestBuilder<Reintento>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setInitialDelay(10, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 20, TimeUnit.SECONDS).build())

    /** true si no queda nada pendiente. */
    @Synchronized fun vaciar(c: Context): Boolean {
        val cripto = Cripto.desde(Ajustes(c).codigo) ?: return true
        val datos = Datos.de(c)
        for (p in datos.pendientes()) {
            if (!publicar(cripto, p.aJson(), guardar = true)) return false
            datos.marcar(p.id, true)
        }
        return true
    }

    private fun publicar(k: Cripto, json: String, guardar: Boolean): Boolean {
        val r = Request.Builder().url("${k.servidor}/${k.canal}")
            .apply { if (!guardar) header("Cache", "no") }
            .post(k.cifrar(json).toRequestBody()).build()
        return try {
            Red.http.newCall(r).execute().use {
                error.value = when {
                    it.isSuccessful -> null
                    it.code == 429 -> "Demasiados envíos seguidos. Se reintenta solo."
                    else -> "El servidor respondió con error ${it.code}. Se reintenta solo."
                }
                it.isSuccessful
            }
        } catch (e: java.io.IOException) { error.value = "Sin conexión a internet. Se envía al volver."; false }
    }

    private var ultimo = 0L
    /** Le dice al monitor que este celular sigue vivo. No se guarda en el servidor. */
    fun latido(c: Context, forzar: Boolean = false) {
        val ctx = c.applicationContext
        hilo.execute {
            val t = SystemClock.elapsedRealtime()
            if (!forzar && ultimo != 0L && t - ultimo < 5 * 60_000) return@execute
            val k = Cripto.desde(Ajustes(ctx).codigo) ?: return@execute
            val bateria = ctx.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val j = JSONObject().put("tipo", Pago.LATIDO).put("hora", System.currentTimeMillis())
                .put("bateria", bateria).put("permiso", Permiso.dado(ctx))
            if (publicar(k, j.toString(), guardar = false)) ultimo = t
        }
    }
}

class Reintento(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result = if (Envio.vaciar(applicationContext)) Result.success() else Result.retry()
}

object Permiso {
    fun dado(c: Context) = c.packageName in NotificationManagerCompat.getEnabledListenerPackages(c)
}

/** Cada 30 min (y al encender el celular): avisa que sigue vivo, reengancha el lector y envía lo pendiente. */
class Latido : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        programar(c)
        if (Permiso.dado(c)) NotificationListenerService.requestRebind(ComponentName(c, ServicioLectura::class.java))
        val espera = goAsync()
        Envio.latido(c); Envio.ahora(c)
        // Da tiempo a que la red termine antes de que Android congele el proceso.
        Thread { Thread.sleep(8_000); espera.finish() }.start()
    }
    companion object {
        fun programar(c: Context) {
            val pi = PendingIntent.getBroadcast(c, 1, Intent(c, Latido::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            c.getSystemService(AlarmManager::class.java)
                .setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 30 * 60_000, pi)
        }
    }
}
