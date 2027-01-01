package pe.pagos

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import java.util.concurrent.TimeUnit
import kotlin.math.abs

object Red {
    /** Con HTTP/2, al cambiar de WiFi a datos se seguiría usando la conexión muerta hasta un minuto: con HTTP/1.1 cada intento abre la suya. */
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().protocols(listOf(Protocol.HTTP_1_1)).connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS).connectionPool(ConnectionPool(2, 40, TimeUnit.SECONDS)).build()
    }

    fun hay(c: Context) = c.getSystemService(ConnectivityManager::class.java).activeNetwork != null

    /**
     * [alVolver] recibe true al entrar a una red (también al pasar de WiFi a datos) y false cuando Android confirma,
     * un momento después, que esa red de verdad llega a internet. Devuelve cómo dejar de escuchar.
     */
    fun vigilar(c: Context, alPerder: () -> Unit, alVolver: (nueva: Boolean) -> Unit): () -> Unit {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            private var comprobada: Network? = null
            override fun onAvailable(n: Network) { http.connectionPool.evictAll(); alVolver(true) }
            override fun onCapabilitiesChanged(n: Network, k: NetworkCapabilities) {
                // También avisa cuando se cayó y volvió el internet del router sin que el WiFi se soltara.
                if (!k.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) { if (n == comprobada) comprobada = null }
                else if (n != comprobada) { comprobada = n; alVolver(false) }
            }
            override fun onLost(n: Network) { comprobada = null; alPerder() }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) } // en algunos Android 11 falla: quedan los reintentos
        return { runCatching { cm.unregisterNetworkCallback(cb) } }
    }
}

/** Hora real, según el servidor. Si la del celular está mal, un pago recién llegado parecería viejo y no sonaría. */
object Reloj {
    /** Hora real menos el tiempo que lleva encendido el celular: sigue valiendo aunque después le cambien la hora. */
    @Volatile private var base: Long? = null
    fun ahora(): Long = base?.let { it + SystemClock.elapsedRealtime() } ?: System.currentTimeMillis()
    /** Cuánto le falta (+) o le sobra (-) a la hora del celular. */
    val desfase get() = ahora() - System.currentTimeMillis()
    fun ajustar(r: Response) {
        val real = (r.headers.getDate("Date") ?: return).time; val suya = System.currentTimeMillis()
        // La hora del servidor viene sin milésimas y con la demora de la red: por pocos segundos se le cree al celular.
        base = (if (abs(real - suya) > 5_000) real else suya) - SystemClock.elapsedRealtime()
    }
}
