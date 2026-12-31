package pe.pagos

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object Red {
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS).pingInterval(30, TimeUnit.SECONDS).build()
    }

    /** Llama a [alVolver] cada vez que el celular recupera internet. Devuelve cómo dejar de escuchar. */
    fun alVolver(c: Context, alVolver: () -> Unit): () -> Unit {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() { override fun onAvailable(n: Network) = alVolver() }
        cm.registerDefaultNetworkCallback(cb)
        return { runCatching { cm.unregisterNetworkCallback(cb) } }
    }
}
