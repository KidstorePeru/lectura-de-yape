package pe.pagos

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); enableEdgeToEdge()
        volumeControlStream = AudioManager.STREAM_MUSIC // Las teclas de volumen suben la voz, no el timbre.
        setContent { Tema { App() } }
    }
    override fun onResume() {
        super.onResume(); ServicioRecepcion.iniciar(this); ServicioRecepcion.quitarAvisos(this)
        // Al volver de los ajustes del celular pudo cambiar la voz.
        if (Voz.problema.value != null || cambiandoVoz) { cambiandoVoz = false; Voz.de(this).recargar() }
    }
    override fun dispatchTouchEvent(e: MotionEvent) = Rebote.ignorar(e) || super.dispatchTouchEvent(e)
    companion object { var cambiandoVoz = false }
}

@Composable
private fun App() {
    val c = LocalContext.current
    var vinculado by remember { mutableStateOf(Cripto.desde(Ajustes(c).codigo) != null) }
    var ajustes by rememberSaveable { mutableStateOf(false) }
    BackHandler(ajustes) { ajustes = false }
    LaunchedEffect(vinculado, ajustes) { Rebote.cambio() }
    when {
        !vinculado -> Bienvenida { vinculado = true }
        ajustes -> PantallaAjustes({ ajustes = false }) { ajustes = false; vinculado = false }
        else -> PantallaPagos { ajustes = true }
    }
}

@Composable
private fun Bienvenida(listo: () -> Unit) {
    val c = LocalContext.current
    var error by rememberSaveable { mutableStateOf(false) }
    var escribir by rememberSaveable { mutableStateOf(false) }
    var texto by rememberSaveable { mutableStateOf("") }
    fun usar(codigo: String) {
        if (Cripto.desde(codigo) == null) { error = true; return }
        Ajustes(c).apply { this.codigo = codigo.trim(); ultimoMensaje = 0; ultimoLatido = 0; latidoEn = 0; pagoEn = 0; bateriaLector = -1; permisoLector = true; desfaseLector = 0; vinculado = true; vinculadoEn = 0 }
        ServicioRecepcion.iniciar(c); listo()
    }
    val camara = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let(::usar) }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(32.dp))
        Text("Recibe tus Yapes en este celular", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text("En el celular que tiene Yape abre Pagos Lector y toca \"Mostrar código QR\". Luego escanéalo desde aquí.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Button({
            error = false; Rebote.cambio(1_000)
            camara.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Apunta al código QR de Pagos Lector").setBeepEnabled(false).setOrientationLocked(true)
                .addExtra(Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, true) // sin esto no usa el mensaje de abajo
                .addExtra(Intents.Scan.MISSING_CAMERA_PERMISSION_DIALOG_MESSAGE, "Falta el permiso de cámara. Actívalo en los ajustes del celular: Apps > Pagos Monitor > Permisos. También puedes usar \"Pegar código de texto\"."))
        }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Icon(Icons.Rounded.QrCodeScanner, null); Spacer(Modifier.width(10.dp)); Text("Escanear código QR") }
        if (!escribir) TextButton({ escribir = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Pegar código de texto") }
        else {
            OutlinedTextField(texto, { texto = it; error = false }, Modifier.fillMaxWidth(), label = { Text("Código de Pagos Lector") }, singleLine = true, isError = error)
            Button({ usar(texto) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = texto.isNotBlank()) { Text("Vincular") }
        }
        if (error) Text("Ese código no es de Pagos Lector. Vuelve a copiarlo o escanéalo.", color = MaterialTheme.colorScheme.error)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PantallaAjustes(volver: () -> Unit, desvincular: () -> Unit) {
    val c = LocalContext.current
    val a = remember { Ajustes(c) }
    var voz by remember { mutableStateOf(a.voz) }
    var nombre by remember { mutableStateOf(a.decirNombre) }
    var codigo by remember { mutableStateOf(a.decirCodigo) }
    var repetir by remember { mutableStateOf(a.repetir) }
    var confirmar by remember { mutableStateOf(false) }
    val sinVoz by Voz.problema.collectAsState()
    val probando by Voz.probando.collectAsState()
    val vista = LocalView.current
    val cambio by Datos.cambios.collectAsState()
    val ahora = ahora()
    val lector = remember(cambio, ahora) {
        if (a.ultimoLatido == 0L) "Todavía no da señales. Envía un aviso de prueba desde Pagos Lector."
        else "Última señal ${Fecha.hace(a.ultimoLatido, ahora)}" + if (a.bateriaLector >= 0) " · Batería ${a.bateriaLector}\u00A0%" else ""
    }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = {
        TopAppBar({ Text("Ajustes") }, navigationIcon = { IconButton(volver) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") } },
            colors = TopAppBarDefaults.topAppBarColors(MaterialTheme.colorScheme.background))
    }) { m ->
        Column(Modifier.padding(m).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Seccion("Voz")
            Tarjeta {
                Opcion("Leer los pagos en voz alta", if (voz) null else "Solo suena una campana", voz) { voz = it; a.voz = it; if (!it) Voz.de(c).silenciar() }
                Opcion("Decir el nombre", null, nombre, voz) { nombre = it; a.decirNombre = it }
                Opcion("Decir el código de seguridad", "Tus clientes también podrían oírlo", codigo, voz) { codigo = it; a.decirCodigo = it }
                Opcion("Repetir dos veces", null, repetir, voz) { repetir = it; a.repetir = it }
                sinVoz?.let { Text(it, Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.error) }
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Mientras suena, el botón lo dice y no acepta otro toque: se nota que respondió y las voces no se acumulan.
                    // Suena igual que sonará un pago con las opciones elegidas.
                    Button({
                        vista.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        Voz.de(c).probar(if (voz) "Prueba de voz. " + Formato.frase(Pago("", Pago.PAGO, 2550, "Juan Pérez", "427", 0, ""), nombre, codigo) else null)
                    }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !probando,
                        colors = ButtonDefaults.buttonColors(disabledContainerColor = MaterialTheme.colorScheme.primary.copy(.6f), disabledContentColor = MaterialTheme.colorScheme.onPrimary)) {
                        Text(if (probando) "Sonando…" else if (voz) "Probar voz" else "Probar campana")
                    }
                    OutlinedButton({
                        MainActivity.cambiandoVoz = true
                        abrirAjustes(c, "Salida de texto a voz", Intent("com.android.settings.TTS_SETTINGS"))
                    }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Cambiar voz") }
                }
                SinVolumen(ahora)
            }
            Seccion("Celular con Yape")
            Tarjeta {
                Text(lector)
                OutlinedButton({ confirmar = true }, Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 48.dp)) { Text("Vincular otro celular") }
            }
            Seccion("Este celular")
            Permisos(ocultarListos = false)
            Version()
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
    if (confirmar) AlertDialog({ confirmar = false; Rebote.cambio() }, title = { Text("¿Vincular otro celular?") },
        text = { Rebote.AlAbrir(); Text("Dejarás de recibir pagos del celular actual. El historial se conserva.") },
        confirmButton = { TextButton({ ServicioRecepcion.detener(c); a.codigo = null; desvincular() }) { Text("Continuar") } },
        dismissButton = { TextButton({ confirmar = false; Rebote.cambio() }) { Text("Cancelar") } })
}

@Composable
private fun Opcion(t: String, detalle: String?, valor: Boolean, activa: Boolean = true, cambiar: (Boolean) -> Unit) =
    // Toda la fila responde, no solo el interruptor.
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(valor, enabled = activa, role = Role.Switch, onValueChange = cambiar).alpha(if (activa) 1f else .5f), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(t); if (detalle != null) Text(detalle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(valor, null)
    }

/** Con el volumen en cero todo parece funcionar, pero no se oye nada. */
@Composable
fun SinVolumen(ahora: Long, enTarjeta: Boolean = false) {
    val c = LocalContext.current
    var toques by remember { mutableIntStateOf(0) }
    if (!remember(ahora, toques) { Volumen.enCero(c) }) return
    val aviso = @Composable {
        Text("El volumen de este celular está en cero: no vas a oír los pagos.", Modifier.padding(top = if (enTarjeta) 0.dp else 12.dp), color = if (enTarjeta) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.error)
        Button({ Volumen.subir(c); toques++ }, Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(min = 48.dp)) { Text("Subir el volumen") }
    }
    if (enTarjeta) Tarjeta(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), MaterialTheme.colorScheme.errorContainer) { aviso() } else Column { aviso() }
}

/** Lo que Android necesita para que los avisos lleguen siempre. */
@Composable
fun Permisos(ocultarListos: Boolean) {
    val c = LocalContext.current
    fun ajustesDeAvisos() = abrirAjustes(c, "Notificaciones de Pagos Monitor", Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName))
    var avisos by remember { mutableStateOf(ServicioRecepcion.puedeAvisar(c)) }
    var bateria by remember { mutableStateOf(Bateria.libre(c)) }
    LifecycleResumeEffect(Unit) { avisos = ServicioRecepcion.puedeAvisar(c); bateria = Bateria.libre(c); onPauseOrDispose { } }
    val pedir = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        avisos = ServicioRecepcion.puedeAvisar(c)
        if (!it) ajustesDeAvisos()
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!avisos || !ocultarListos) Paso(avisos, Icons.Rounded.NotificationsActive, "Mostrar avisos", "Para ver cada pago aunque uses otra app.", "Permitir") {
            val falta = Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            if (falta) { Rebote.cambio(1_000); pedir.launch(Manifest.permission.POST_NOTIFICATIONS) } else ajustesDeAvisos()
        }
        if (!bateria || !ocultarListos) Paso(bateria, Icons.Rounded.BatteryChargingFull, "Funcionar con la pantalla apagada", "Evita que Android corte la conexión.", "Permitir") { Bateria.pedir(c) }
    }
}
