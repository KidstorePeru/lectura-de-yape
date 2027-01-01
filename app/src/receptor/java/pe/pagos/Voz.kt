package pe.pagos

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/**
 * Campana y luego la lectura en español. Los avisos hacen cola, no se pisan.
 * Android reinicia el motor de voz cuando lo actualiza y entonces deja de contestar: aquí se abre de nuevo y se repite la frase.
 * La campana no depende de ese motor. Ninguna espera es infinita: un aviso trabado no puede callar a los siguientes.
 */
class Voz private constructor(private val c: Context) {
    private class Aviso(val prueba: Boolean, val texto: () -> String?)
    private enum class Motor { CERRADO, ABRIENDO, LISTO, SIN_ESPANOL }

    private val hilo = Handler(Looper.getMainLooper())
    private val audio = c.getSystemService(AudioManager::class.java)
    private val atributos = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val foco = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(atributos).build()

    private val cola = ArrayDeque<Aviso>()
    private var actual: Aviso? = null
    /** Ya sonó la campana del aviso actual y falta decir la frase. */
    private var porDecir: String? = null
    private var intentos = 0
    private var limite = 0L
    private var turno = 0
    private var vigia: Runnable? = null
    /** Apagaron la voz mientras sonaba la campana de este aviso. */
    private var callado: Aviso? = null
    /** El aviso anterior no se pudo leer: hasta que el motor vuelva a hablar, las campanas que siguen no lo esperan. */
    private var sinLeer = false

    private var tts: TextToSpeech? = null
    private var motor = Motor.CERRADO
    private var apertura = 0
    private var revisado = 0L
    private var elegirOtraVez = false
    /** Motores instalados: primero el que eligió el dueño del celular (null) y después los demás. */
    private var motores: List<String?> = listOf(null)
    private var cual = 0
    private var reintentado = false

    /** Abre el motor por adelantado: el primer aviso no tiene que esperarlo. */
    fun preparar() = hilo.post { if (motor == Motor.CERRADO && actual == null) abrir() }

    /** [texto] se pide justo antes de sonar: la cola pudo demorarse. null = solo la campana; NADA = ya no viene al caso. */
    fun decir(texto: () -> String?) = poner(Aviso(false, texto))

    /** Hay otro aviso esperando. */
    val hayMas get() = cola.isNotEmpty()

    /** null = solo la campana. */
    fun probar(frase: String?) {
        if (probando.value) return
        probando.value = true
        poner(Aviso(true) { frase })
    }

    /** Para usar la voz que se acaba de elegir o instalar en los ajustes del celular. */
    fun recargar() = hilo.post { elegirOtraVez = true; if (actual == null) renovar() }

    /** Corta la frase que está sonando. Los avisos que esperan siguen, pero ya solo con la campana. */
    fun silenciar() = hilo.post { if (porDecir != null) { runCatching { tts?.stop() }; terminar() } else callado = actual }

    fun callar() = hilo.post {
        cola.clear(); probando.value = false; runCatching { tts?.stop() }
        if (actual != null) terminar()
        cerrar()
    }

    private fun poner(a: Aviso) { hilo.post {
        cola += a
        // Un pago de verdad no espera a que termine la prueba.
        if (actual == null) siguiente() else if ((actual?.prueba == true || sinLeer) && porDecir != null) { runCatching { tts?.stop() }; terminar() }
    } }

    private fun siguiente() {
        val a = cola.removeFirstOrNull()
        actual = a
        if (a == null) { audio.abandonAudioFocusRequest(foco); if (elegirOtraVez) renovar(); return }
        val frase = a.texto()
        if (frase == NADA) return terminar()
        audio.requestAudioFocus(foco)
        intentos = 0; limite = SystemClock.elapsedRealtime() + 25_000
        // Pudieron instalar una voz en español desde la última vez.
        if (frase != null && motor == Motor.SIN_ESPANOL && SystemClock.elapsedRealtime() - revisado > 60_000) cerrar()
        campana { if (actual === a) { porDecir = frase.takeIf { callado !== a }; if (porDecir == null || ((a.prueba || sinLeer) && hayMas)) terminar() else leer() } }
    }

    private fun terminar() {
        sinVigia(); turno++; porDecir = null
        if (actual?.prueba == true) probando.value = false
        siguiente()
    }

    private fun campana(luego: () -> Unit) {
        val m = runCatching { MediaPlayer.create(c, R.raw.campana, atributos, audio.generateAudioSessionId()) }.getOrNull()
        var falta = true
        val fin = { if (falta) { falta = false; sinVigia(); runCatching { m?.release() }; luego() } }
        vigilar(3_000, fin)
        if (m == null) return fin()
        m.setOnCompletionListener { fin() }
        m.setOnErrorListener { _, _, _ -> fin(); true }
        runCatching { m.start() }.onFailure { fin() }
    }

    private fun leer() {
        val f = porDecir ?: return
        when (motor) {
            Motor.ABRIENDO -> Unit // abierto() vuelve a llamar aquí
            Motor.CERRADO -> abrir()
            Motor.SIN_ESPANOL -> terminar()
            Motor.LISTO -> {
                val id = (++turno).toString()
                vigilar(6_000) { fallo() }
                if (runCatching { tts?.speak(f, TextToSpeech.QUEUE_FLUSH, null, id) }.getOrNull() != TextToSpeech.SUCCESS) fallo()
            }
        }
    }

    /** El motor no dijo la frase: se cierra y se prueba con uno nuevo. Al tercer fallo se sigue con el próximo aviso. */
    private fun fallo() {
        sinVigia(); turno++; cerrar()
        if (++intentos > 2 || SystemClock.elapsedRealtime() > limite) { sinLeer = true; problema.value = NO_RESPONDE; terminar(); return }
        vigilar(if (intentos == 1) 200 else 3_000) { leer() }
    }

    /* ---------- Motor de voz ---------- */
    private fun abrir() {
        motor = Motor.ABRIENDO
        val esta = ++apertura
        // Contesta desde otro hilo y, si está dañado, nunca.
        tts = TextToSpeech(c, { r -> hilo.post { if (esta == apertura) abierto(r == TextToSpeech.SUCCESS) } }, motores[cual])
        hilo.postDelayed({ if (esta == apertura && motor == Motor.ABRIENDO) abierto(false) }, 8_000)
    }

    private fun abierto(responde: Boolean) {
        val t = tts
        if (motores.size == 1 && t != null) motores = listOf<String?>(null) + runCatching { t.engines.map { it.name } - t.defaultEngine }.getOrDefault(emptyList())
        if (responde && t != null && elegirVoz(t)) {
            motor = Motor.LISTO; problema.value = null
            t.setAudioAttributes(atributos)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                private fun si(id: String?, hacer: () -> Unit) { hilo.post { if (id == turno.toString() && porDecir != null) hacer() } }
                override fun onStart(id: String?) = si(id) { sinLeer = false; vigilar(5_000L + (porDecir?.length ?: 0) * 150) { runCatching { t.stop() }; terminar() } }
                override fun onDone(id: String?) = si(id) { terminar() }
                @Deprecated("") override fun onError(id: String?) = si(id) { fallo() }
                override fun onError(id: String?, codigo: Int) = si(id) { fallo() }
            })
            return leer()
        }
        cerrar()
        // Este motor no sirve: quizá otro de los instalados sí tenga voz en español.
        if (cual < motores.lastIndex) {
            // El que eligió el dueño no contestó, quizá porque el celular recién encendió: mientras tanto habla otro y a los 5 minutos se prueba una vez más.
            if (cual == 0 && !responde && !reintentado) { reintentado = true; hilo.postDelayed(::recargar, 5 * 60_000) }
            cual++; return abrir()
        }
        cual = 0
        if (responde) { motor = Motor.SIN_ESPANOL; revisado = SystemClock.elapsedRealtime(); problema.value = SIN_ESPANOL; leer() }
        else if (porDecir != null) fallo()
        else { problema.value = NO_RESPONDE; hilo.postDelayed(::preparar, 60_000) }
    }

    private fun cerrar() { apertura++; motor = Motor.CERRADO; runCatching { tts?.shutdown() }; tts = null }
    private fun renovar() { elegirOtraVez = false; motores = listOf(null); cual = 0; cerrar(); abrir() }

    /** La voz que el dueño eligió en los ajustes del celular, si es en español. Si no, la más cercana a Perú que funcione sin internet. */
    private fun elegirVoz(t: TextToSpeech): Boolean {
        val todas = runCatching { t.voices }.getOrNull().orEmpty().filter { it != null && pais(it) != null && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
        // Si acaba de fallar, pudo ser una voz que necesita internet.
        val suya = runCatching { t.defaultVoice }.getOrNull()?.takeIf { it in todas && !(intentos > 0 && it.isNetworkConnectionRequired) }
        val v = suya ?: todas.minWithOrNull(compareBy<Voice>({ it.isNetworkConnectionRequired }, { pais(it) }, { -it.quality }, { it.name }))
        return (v != null && t.setVoice(v) == TextToSpeech.SUCCESS) ||
            PAISES.any { runCatching { t.setLanguage(Locale("es", it)) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED) >= TextToSpeech.LANG_AVAILABLE }
    }
    /** null si no es una voz en español; si lo es, su orden de preferencia. */
    private fun pais(v: Voice): Int? {
        if (runCatching { v.locale.isO3Language }.getOrNull() != "spa") return null
        return PAISES.indexOf(v.locale.country.take(2)).let { if (it < 0) PAISES.size else it }
    }

    private fun vigilar(ms: Long, hacer: () -> Unit) { sinVigia(); vigia = Runnable { vigia = null; hacer() }.also { hilo.postDelayed(it, ms) } }
    private fun sinVigia() { vigia?.let(hilo::removeCallbacks); vigia = null }

    companion object {
        const val NADA = ""
        private val PAISES = listOf("PE", "US", "MX", "CO", "AR", "CL", "ES")
        private const val SIN_ESPANOL = "Este celular no tiene una voz en español: por ahora solo sonará la campana. Toca \"Cambiar voz\" e instala una."
        private const val NO_RESPONDE = "La voz del celular no responde: por ahora solo sonará la campana. Toca \"Cambiar voz\" para revisarla o reinicia el celular."
        /** Por qué no se pueden leer los pagos en voz alta; null = todo bien. */
        val problema = MutableStateFlow<String?>(null)
        /** true desde que se toca "Probar voz" hasta que termina de sonar. */
        val probando = MutableStateFlow(false)
        private var unica: Voz? = null
        /** Solo desde el hilo principal. */
        fun de(c: Context): Voz = unica ?: Voz(c.applicationContext).also { unica = it }
    }
}

object Volumen {
    private fun audio(c: Context) = c.getSystemService(AudioManager::class.java)
    fun enCero(c: Context) = audio(c).run { isStreamMute(AudioManager.STREAM_MUSIC) || getStreamVolume(AudioManager.STREAM_MUSIC) == 0 }
    fun subir(c: Context) { audio(c).run { runCatching { adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0); setStreamVolume(AudioManager.STREAM_MUSIC, getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 3 / 4, AudioManager.FLAG_SHOW_UI) } } }
}
