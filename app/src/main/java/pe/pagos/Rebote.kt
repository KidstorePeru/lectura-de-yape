package pe.pagos

import android.os.SystemClock
import android.view.MotionEvent
import android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.delay

/**
 * El segundo toque de un doble toque caería en lo que acaba de aparecer debajo del dedo: lo cerraría al instante
 * (y parecería que el botón no respondió) o apretaría otra cosa. Por eso, apenas cambia la pantalla, no se atiende.
 */
object Rebote {
    private const val INSTANTE = 300L
    private var hasta = 0L
    private var ignorado = false

    fun cambio(ms: Long = INSTANTE) { hasta = SystemClock.uptimeMillis() + ms }

    /** Un toque que empieza en ese instante se ignora entero, hasta que se levanta el dedo. */
    fun ignorar(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) ignorado = e.eventTime < hasta
        return ignorado
    }

    /** Va dentro de cada ventana que se abre encima: los toques de ese instante la atraviesan y los descarta la pantalla de abajo. */
    @Composable
    fun AlAbrir() {
        val ventana = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(ventana) {
            cambio(); ventana?.addFlags(FLAG_NOT_TOUCHABLE)
            try { delay(INSTANTE) } finally { ventana?.clearFlags(FLAG_NOT_TOUCHABLE) }
        }
    }
}
