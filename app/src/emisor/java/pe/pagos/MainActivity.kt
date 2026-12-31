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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); enableEdgeToEdge()
        Ajustes(this).apply { if (Cripto.desde(codigo)?.servidor != BuildConfig.SERVIDOR) codigo = Cripto.nuevoCodigo(BuildConfig.SERVIDOR) }
        setContent { Tema { App() } }
    }
    override fun onResume() { super.onResume(); Latido.programar(this); Envio.latido(this); Envio.ahora(this) }
}

@Composable
private fun App() {
    var qr by rememberSaveable { mutableStateOf(false) }
    BackHandler(qr) { qr = false }
    if (qr) Vincular { qr = false } else Inicio { qr = true }
}

@Composable
private fun Inicio(verQr: () -> Unit) {
    val c = LocalContext.current
    var permiso by remember { mutableStateOf(Permiso.dado(c)) }
    var bateria by remember { mutableStateOf(Bateria.libre(c)) }
    LifecycleResumeEffect(Unit) { permiso = Permiso.dado(c); bateria = Bateria.libre(c); onPauseOrDispose { } }
    val cambio by Datos.cambios.collectAsState()
    val error by Envio.error.collectAsState()
    val lista = remember(cambio) { Datos.de(c).recientes(40) }
    val pendientes = lista.count { !it.listo }
    val ahora = ahora()

    LazyColumn(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(if (permiso) Verde else Color(0xFF8A4B00)).padding(20.dp)) {
                Text("Pagos Lector", color = Color.White.copy(.85f), style = MaterialTheme.typography.titleSmall)
                Text(if (permiso) "Leyendo tus Yapes" else "Falta un permiso", color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(when {
                    !permiso -> "Sin el permiso de abajo, este celular no puede ver los pagos."
                    error != null -> error!!
                    pendientes > 0 -> "Enviando $pendientes…"
                    else -> "Deja este celular encendido y con internet."
                }, color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Paso(permiso, Icons.Rounded.NotificationsActive, "Leer los avisos de Yape", "Activa \"Pagos Lector\" en la lista que se abre.", "Dar permiso") {
                    c.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
                // Desde Android 13, las apps instaladas desde un archivo necesitan este paso oficial antes de dar el permiso.
                if (!permiso && Build.VERSION.SDK_INT >= 33) Tarjeta {
                    Text("¿El permiso sale bloqueado o en gris?", fontWeight = FontWeight.SemiBold)
                    Text("Toca el botón, abre el menú ⋮ de arriba y elige \"Permitir ajustes restringidos\". Luego vuelve a \"Dar permiso\".",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton({ c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) },
                        Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 48.dp)) { Text("Desbloquear el permiso") }
                }
                Paso(bateria, Icons.Rounded.BatteryChargingFull, "Funcionar con la pantalla apagada", "Evita que Android cierre la app para ahorrar batería.", "Permitir") { Bateria.pedir(c) }
                Tarjeta {
                    Text("Celular que recibe los avisos", fontWeight = FontWeight.SemiBold)
                    Text("Abre Pagos Monitor en ese celular y escanea este código QR.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(verQr, Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.QrCode2, null); Spacer(Modifier.width(8.dp)); Text("Mostrar código QR")
                    }
                    OutlinedButton({
                        Datos.de(c).agregar(Pago(UUID.randomUUID().toString(), Pago.PRUEBA, 100, "Prueba", "123", System.currentTimeMillis(), "Aviso de prueba"))
                        Envio.ahora(c); Envio.latido(c, forzar = true)
                    }, Modifier.padding(top = 4.dp).fillMaxWidth().heightIn(min = 48.dp)) { Text("Enviar aviso de prueba") }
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
                            Pago.OCULTO -> "Android ocultó este aviso"; else -> "No es un pago recibido"
                        }, fontWeight = FontWeight.SemiBold)
                        Text(when {
                            p.tipo == Pago.IGNORADO -> "No se envió · ${Fecha.hace(p.hora, ahora)}"
                            p.listo -> "Enviado · ${Fecha.hace(p.hora, ahora)}"
                            else -> "Esperando internet · ${Fecha.hace(p.hora, ahora)}"
                        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (p.tipo == Pago.PAGO) Text(Formato.soles(p.centimos), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.titleMedium)
                }
                if (p.tipo == Pago.IGNORADO || p.tipo == Pago.OCULTO) Text(p.texto, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, maxLines = 4)
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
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
        TopAppBar({ Text("Vincular el otro celular") }, navigationIcon = { IconButton(volver) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") } },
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
    if (confirmar) AlertDialog({ confirmar = false }, title = { Text("¿Crear un código nuevo?") },
        text = { Text("Los celulares ya vinculados dejarán de recibir pagos hasta que escaneen el código nuevo.") },
        confirmButton = { TextButton({ codigo = Cripto.nuevoCodigo(BuildConfig.SERVIDOR); Ajustes(c).codigo = codigo; confirmar = false }) { Text("Crear código") } },
        dismissButton = { TextButton({ confirmar = false }) { Text("Cancelar") } })
}

private fun qr(t: String): Bitmap {
    val m = QRCodeWriter().encode(t, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 1))
    return Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888).apply {
        for (x in 0 until width) for (y in 0 until height) setPixel(x, y, if (m[x, y]) -0x1000000 else -1)
    }
}
