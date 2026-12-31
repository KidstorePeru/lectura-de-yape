package pe.pagos

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) { super.onCreate(b); enableEdgeToEdge(); setContent { Tema { App() } } }
    override fun onResume() { super.onResume(); ServicioRecepcion.iniciar(this) }
}

@Composable
private fun App() {
    val c = LocalContext.current
    var vinculado by remember { mutableStateOf(Cripto.desde(Ajustes(c).codigo) != null) }
    var ajustes by rememberSaveable { mutableStateOf(false) }
    BackHandler(ajustes) { ajustes = false }
    when {
        !vinculado -> Bienvenida { vinculado = true }
        ajustes -> PantallaAjustes({ ajustes = false }) { ajustes = false; vinculado = false }
        else -> PantallaPagos { ajustes = true }
    }
}

@Composable
private fun Bienvenida(listo: () -> Unit) {
    val c = LocalContext.current
    var error by remember { mutableStateOf(false) }
    var escribir by remember { mutableStateOf(false) }
    var texto by remember { mutableStateOf("") }
    fun usar(codigo: String) {
        if (Cripto.desde(codigo) == null) { error = true; return }
        Ajustes(c).apply { this.codigo = codigo.trim(); ultimoMensaje = 0; ultimoLatido = 0; bateriaLector = -1; permisoLector = true }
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
            error = false
            camara.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Apunta al código QR de Pagos Lector").setBeepEnabled(false).setOrientationLocked(true))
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
    val hayVoz by Voz.disponible.collectAsState()
    val cambio by Datos.cambios.collectAsState()
    val ahora = ahora()
    val lector = remember(cambio, ahora) {
        if (a.ultimoLatido == 0L) "Todavía no da señales. Envía un aviso de prueba desde Pagos Lector."
        else "Última señal ${Fecha.hace(a.ultimoLatido, ahora)}" + if (a.bateriaLector >= 0) " · Batería ${a.bateriaLector} %" else ""
    }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = {
        TopAppBar({ Text("Ajustes") }, navigationIcon = { IconButton(volver) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") } },
            colors = TopAppBarDefaults.topAppBarColors(MaterialTheme.colorScheme.background))
    }) { m ->
        Column(Modifier.padding(m).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Seccion("Voz")
            Tarjeta {
                Opcion("Leer los pagos en voz alta", if (voz) null else "Solo suena una campana", voz) { voz = it; a.voz = it }
                Opcion("Decir el nombre", null, nombre, voz) { nombre = it; a.decirNombre = it }
                Opcion("Decir el código de seguridad", "Tus clientes también podrían oírlo", codigo, voz) { codigo = it; a.decirCodigo = it }
                Opcion("Repetir dos veces", null, repetir, voz) { repetir = it; a.repetir = it }
                if (hayVoz == false) Text("Este celular no tiene una voz en español instalada. Por ahora solo sonará la campana.", Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ ServicioRecepcion.iniciar(c, probarVoz = true) }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Probar voz") }
                    OutlinedButton({ runCatching { c.startActivity(Intent("com.android.settings.TTS_SETTINGS")) } }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Cambiar voz") }
                }
            }
            Seccion("Celular con Yape")
            Tarjeta {
                Text(lector)
                OutlinedButton({ confirmar = true }, Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 48.dp)) { Text("Vincular otro celular") }
            }
            Seccion("Este celular")
            Permisos(ocultarListos = false)
            Spacer(Modifier.height(24.dp).windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
    if (confirmar) AlertDialog({ confirmar = false }, title = { Text("¿Vincular otro celular?") },
        text = { Text("Dejarás de recibir pagos del celular actual. El historial se conserva.") },
        confirmButton = { TextButton({ ServicioRecepcion.detener(c); a.codigo = null; desvincular() }) { Text("Continuar") } },
        dismissButton = { TextButton({ confirmar = false }) { Text("Cancelar") } })
}

@Composable
private fun Opcion(t: String, detalle: String?, valor: Boolean, activa: Boolean = true, cambiar: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(t); if (detalle != null) Text(detalle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(valor, cambiar, enabled = activa)
    }

/** Lo que Android necesita para que los avisos lleguen siempre. */
@Composable
fun Permisos(ocultarListos: Boolean) {
    val c = LocalContext.current
    fun puedeAvisar() = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    var avisos by remember { mutableStateOf(puedeAvisar()) }
    var bateria by remember { mutableStateOf(Bateria.libre(c)) }
    LifecycleResumeEffect(Unit) { avisos = puedeAvisar(); bateria = Bateria.libre(c); onPauseOrDispose { } }
    val pedir = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        avisos = it
        if (!it) c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName))
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!avisos || !ocultarListos) Paso(avisos, Icons.Rounded.NotificationsActive, "Mostrar avisos", "Para ver cada pago aunque uses otra app.", "Permitir") {
            if (Build.VERSION.SDK_INT >= 33) pedir.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!bateria || !ocultarListos) Paso(bateria, Icons.Rounded.BatteryChargingFull, "Funcionar con la pantalla apagada", "Evita que Android corte la conexión.", "Permitir") { Bateria.pedir(c) }
    }
}
