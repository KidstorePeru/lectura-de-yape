package pe.pagos

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.provider.Settings
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import java.util.UUID
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); enableEdgeToEdge()
        Ajustes(this).apply { if (Cripto.desde(codigo)?.servidor != BuildConfig.SERVIDOR) codigo = Cripto.mudar(codigo, BuildConfig.SERVIDOR) }
        setContent { Tema { App() } }
    }
    override fun onResume() { super.onResume(); Latido.programar(this); ServicioLectura.repasar(this); Envio.ahora(this) }
    override fun dispatchTouchEvent(e: MotionEvent) = Rebote.ignorar(e) || super.dispatchTouchEvent(e)
}

@Composable
private fun App() {
    var qr by rememberSaveable { mutableStateOf(false) }
    BackHandler(qr) { qr = false }
    LaunchedEffect(qr) { Rebote.cambio() }
    if (qr) Vincular { qr = false } else Inicio { qr = true }
}

@Composable
private fun Inicio(verQr: () -> Unit) {
    val c = LocalContext.current
    var dado by remember { mutableStateOf(Permiso.dado(c)) }
    var bateria by remember { mutableStateOf(Bateria.libre(c)) }
    LifecycleResumeEffect(Unit) { dado = Permiso.dado(c); bateria = Bateria.libre(c); onPauseOrDispose { } }
    val conectado by ServicioLectura.conectado.collectAsState()
    val permiso = dado || conectado
    // Recién dado el permiso, Android tarda un momento en conectar la lectura: solo es un problema si no lo hace ni pidiéndoselo.
    val cortado by produceState(false, permiso, conectado) { value = false; if (permiso && !conectado) { delay(4_000); ServicioLectura.reconectar(c); delay(6_000); value = true } }
    val leyendo = permiso && !cortado
    val cambio by Datos.cambios.collectAsState()
    val error by Envio.error.collectAsState()
    val lista = remember(cambio) { Datos.de(c).recientes(40) }
    val porEnviar = remember(cambio) { runCatching { Datos.de(c).porEnviar() }.getOrDefault(0) }
    var idPrueba by rememberSaveable { mutableStateOf<String?>(null) }
    val prueba = lista.firstOrNull { it.id == idPrueba }
    val ahora = ahora()
    val lleno = remember(ahora) { sinEspacio(c) }

    LazyColumn(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(if (leyendo && error == null && !lleno) Verde else Color(0xFF8A4B00)).padding(20.dp)) {
                Text("Pagos Lector", color = Color.White.copy(.85f), style = MaterialTheme.typography.titleSmall)
                Text(if (!permiso) "Falta un permiso" else if (!leyendo) "Lectura detenida" else if (error != null) "Sin conexión" else if (lleno) "Celular sin espacio" else "Leyendo tus Yapes", color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(when {
                    !permiso -> "Sin el permiso de abajo, este celular no puede ver los pagos."
                    cortado -> "Android dejó de pasar los avisos a esta app. Reactívala con el botón de abajo."
                    error != null -> error!! + if (porEnviar > 0) " Por enviar: $porEnviar." else ""
                    lleno -> "Los pagos se envían, pero podrían no quedar guardados aquí. Borra fotos, videos o apps que no uses."
                    abs(Reloj.desfase) > 5 * 60_000 -> "La fecha o la hora de este celular está mal. Corrígela en los ajustes del celular."
                    porEnviar > 0 -> "Enviando $porEnviar…"
                    !bateria -> "Falta un paso: permite que funcione con la pantalla apagada."
                    else -> "Deja este celular encendido y con internet."
                }, color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Paso(leyendo, Icons.Rounded.NotificationsActive, "Leer los avisos de Yape",
                    if (cortado) "En la lista que se abre, apaga \"Pagos Lector\" y vuelve a encenderlo. Si sigue igual, reinicia el celular."
                    else "Activa \"Pagos Lector\" en la lista que se abre.", if (cortado) "Reactivar" else "Dar permiso") {
                    abrirAjustes(c, "Acceso a notificaciones", Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
                // Desde Android 13, las apps instaladas desde un archivo necesitan este paso oficial antes de dar el permiso.
                if (!permiso && Build.VERSION.SDK_INT >= 33) Tarjeta {
                    Text("¿El permiso sale bloqueado o en gris?", fontWeight = FontWeight.SemiBold)
                    // Android solo muestra esa opción después de que el permiso fue rechazado una vez.
                    Text("1. Toca \"Dar permiso\" e intenta activar \"Pagos Lector\". Android mostrará un aviso: ciérralo.\n" +
                        "2. Vuelve aquí y toca el botón de abajo. Abre el menú ⋮ de arriba y elige \"Permitir ajustes restringidos\" (en algunos celulares, \"Permitir configuración restringida\").\n" +
                        "3. Vuelve a \"Dar permiso\" y actívalo.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton({ abrirAjustes(c, "Aplicaciones > Pagos Lector", Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) },
                        Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 48.dp)) { Text("Desbloquear el permiso") }
                }
                Paso(bateria, Icons.Rounded.BatteryChargingFull, "Funcionar con la pantalla apagada", "Evita que Android cierre la app para ahorrar batería.", "Permitir") { Bateria.pedir(c) }
                Tarjeta {
                    Text("Celular que recibe los avisos", fontWeight = FontWeight.SemiBold)
                    Text("Abre Pagos Monitor en ese celular y escanea este código QR.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(verQr, Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.QrCode2, null); Spacer(Modifier.width(8.dp)); Text("Mostrar código QR")
                    }
                    // Mientras se envía, el botón lo dice y no acepta otro toque.
                    val enviando = prueba?.listo == false
                    OutlinedButton({
                        val p = Pago(UUID.randomUUID().toString(), Pago.PRUEBA, 0, null, null, System.currentTimeMillis(), "Aviso de prueba")
                        idPrueba = p.id; Envio.agregar(c, p); Envio.ahora(c, forzarLatido = true)
                    }, Modifier.padding(top = 4.dp).fillMaxWidth().heightIn(min = 48.dp), enabled = !enviando) { Text(if (enviando) "Enviando…" else "Enviar aviso de prueba") }
                    if (prueba != null) Text(when {
                        !prueba.listo -> error ?: "Enviando…"
                        leyendo -> "Enviado. Debe sonar en el otro celular."
                        else -> "Enviado: la conexión funciona. Pero este celular todavía no lee los avisos de Yape."
                    }, Modifier.padding(top = 4.dp).fillMaxWidth(),
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, color = if (prueba.listo) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item { Box(Modifier.padding(horizontal = 16.dp)) { Seccion("Últimos avisos de Yape") } }
        if (lista.isEmpty()) item {
            Text("Todavía no hay avisos. Cuando te yapeen, aparecerán aquí.", Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(lista, key = { it.id }) { p ->
            Tarjeta(Modifier.padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(when (p.tipo) {
                            Pago.PAGO -> p.nombre ?: "Sin nombre"; Pago.PRUEBA -> "Aviso de prueba"
                            Pago.OCULTO -> "Aviso que no se pudo leer"; else -> "No es un pago recibido"
                        }, fontWeight = FontWeight.SemiBold)
                        Text(when {
                            p.tipo == Pago.IGNORADO -> "No se envió · ${Fecha.hace(p.hora, ahora)}"
                            p.listo -> "Enviado · ${Fecha.hace(p.hora, ahora)}"
                            else -> "Por enviar · ${Fecha.hace(p.hora, ahora)}"
                        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (p.tipo == Pago.PAGO) Text(Formato.soles(p.centimos), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.titleMedium)
                }
                if (p.tipo == Pago.IGNORADO || p.tipo == Pago.OCULTO) Text(p.texto, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, maxLines = 4)
            }
        }
        item { Version() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Vincular(volver: () -> Unit) {
    val c = LocalContext.current
    var codigo by remember { mutableStateOf(Ajustes(c).codigo!!) }
    var confirmar by remember { mutableStateOf(false) }
    var copiado by remember(codigo) { mutableStateOf(false) }
    val qr = remember(codigo) { qr(codigo) }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = {
        TopAppBar({ Text("Vincular celular", maxLines = 1, overflow = TextOverflow.Ellipsis) }, navigationIcon = { IconButton(volver) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") } },
            colors = TopAppBarDefaults.topAppBarColors(MaterialTheme.colorScheme.background))
    }) { m ->
        LazyColumn(Modifier.padding(m).fillMaxSize(), contentPadding = PaddingValues(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { Text("En el otro celular abre Pagos Monitor, toca \"Escanear código QR\" y apunta aquí.", textAlign = TextAlign.Center) }
            item { Image(qr.asImageBitmap(), "Código QR para vincular", Modifier.size(280.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(12.dp), filterQuality = FilterQuality.None) }
            item { Text("No compartas este código: quien lo tenga puede ver tus pagos.", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
            item {
                OutlinedButton({
                    val clip = ClipData.newPlainText("Código", codigo)
                    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                    c.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip); copiado = true
                }, Modifier.heightIn(min = 48.dp)) { Text(if (copiado) "Código copiado" else "Copiar código de texto") }
            }
            item { TextButton({ confirmar = true }) { Text("Crear un código nuevo") } }
        }
    }
    if (confirmar) AlertDialog({ confirmar = false; Rebote.cambio() }, title = { Text("¿Crear un código nuevo?") },
        text = { Rebote.AlAbrir(); Text("Los celulares ya vinculados dejarán de recibir pagos hasta que escaneen el código nuevo.") },
        confirmButton = { TextButton({
            Ajustes(c).apply { anteriores += this.codigo!!; codigo = Cripto.nuevoCodigo(BuildConfig.SERVIDOR); this.codigo = codigo }
            confirmar = false; Rebote.cambio(); Envio.ahora(c)
        }) { Text("Crear código") } },
        dismissButton = { TextButton({ confirmar = false; Rebote.cambio() }) { Text("Cancelar") } })
}

private fun qr(t: String): Bitmap {
    val m = QRCodeWriter().encode(t, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 1))
    return Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888).apply {
        for (x in 0 until width) for (y in 0 until height) setPixel(x, y, if (m[x, y]) -0x1000000 else -1)
    }
}
