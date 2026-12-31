package pe.pagos

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/** Campana + lectura en español. Los avisos seguidos hacen cola, no se pisan. */
class Voz(private val c: Context) {
    private val principal = Handler(Looper.getMainLooper())
    private val audio = c.getSystemService(AudioManager::class.java)
    private val atributos = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val foco = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(atributos).build()
    private val espera = mutableListOf<String?>()
    private var estado = INICIANDO
    private var n = 0
    private lateinit var tts: TextToSpeech

    init { tts = TextToSpeech(c) { r -> principal.post { iniciar(r) } } }

    private fun iniciar(r: Int) {
        val idioma = if (r != TextToSpeech.SUCCESS) null else
            listOf(Locale("es", "PE"), Locale("es", "US"), Locale("es", "MX"), Locale("es", "ES"), Locale("es"))
                .firstOrNull { runCatching { tts.isLanguageAvailable(it) }.getOrDefault(-2) >= TextToSpeech.LANG_AVAILABLE }
        if (idioma != null) {
            tts.language = idioma
            tts.setAudioAttributes(atributos)
            tts.addEarcon(CAMPANA, c.packageName, R.raw.campana)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) = fin(id)
                @Deprecated("") override fun onError(id: String?) = fin(id)
                override fun onError(id: String?, codigo: Int) = fin(id)
            })
        }
        estado = if (idioma != null) LISTA else SIN_VOZ
        disponible.value = idioma != null
        espera.toList().also { espera.clear() }.forEach(::decir)
    }

    private fun fin(id: String?) { if (id == n.toString()) audio.abandonAudioFocusRequest(foco) }

    /** [frase] null = solo la campana. */
    fun decir(frase: String?) {
        principal.post {
            when (estado) {
                INICIANDO -> espera += frase
                SIN_VOZ -> MediaPlayer.create(c, R.raw.campana)?.apply { setOnCompletionListener { it.release() }; start() }
                else -> {
                    audio.requestAudioFocus(foco)
                    tts.playEarcon(CAMPANA, TextToSpeech.QUEUE_ADD, null, (++n).toString())
                    if (frase != null) tts.speak(frase, TextToSpeech.QUEUE_ADD, null, (++n).toString())
                }
            }
        }
    }

    fun cerrar() { tts.shutdown() }

    companion object {
        private const val INICIANDO = 0; private const val LISTA = 1; private const val SIN_VOZ = 2
        private const val CAMPANA = "[campana]"
        /** null = todavía no se sabe. */
        val disponible = MutableStateFlow<Boolean?>(null)
    }
}
