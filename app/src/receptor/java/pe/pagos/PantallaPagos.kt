package pe.pagos

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PantallaPagos(abrirAjustes: () -> Unit) {
    val c = LocalContext.current
    val a = remember { Ajustes(c) }
    val cambio by Datos.cambios.collectAsState()
    val conexion by ServicioRecepcion.conexion.collectAsState()
    val ahora = ahora()
    val hoy = Fecha.dia(ahora)
    var dias by rememberSaveable { mutableIntStateOf(1) }
    var buscar by rememberSaveable { mutableStateOf("") }
    var voz by remember { mutableStateOf(a.voz) }
    var abierto by remember { mutableStateOf<String?>(null) }

    val desde = Fecha.inicio(hoy.minusDays(dias - 1L))
    // Con "Todo" pueden ser miles: se leen sin detener la pantalla. Diez minutos de más, para notar repetidos alrededor de la medianoche.
    val leidos by produceState<List<Pago>?>(null, cambio, desde) {
        value = withContext(Dispatchers.IO) { runCatching { Datos.de(c).desde(desde - Reglas.DIEZ_MIN) }.getOrNull() } ?: value.orEmpty()
    }
    val todos = remember(leidos, desde) { leidos.orEmpty().filter { it.hora >= desde } }
    val dobles = remember(leidos) { Reglas.repetidos(leidos.orEmpty()) }
    val lista = remember(todos, buscar) { todos.filter { Reglas.coincide(it, buscar) } }
    val porDia = remember(lista) { lista.groupBy { Fecha.dia(it.hora) } }
    // La lista abre en "Hoy": sin esto, los que llegaron tarde y son de ayer parecerían perdidos.
    var antes by remember(cambio) { mutableLongStateOf(a.tardeDesde) }
    LaunchedEffect(antes, desde) { if (antes >= desde) { a.tardeDesde = 0; antes = 0 } }
    val delDia = remember(todos, hoy) { todos.filter { it.tipo == Pago.PAGO && Fecha.dia(it.hora) == hoy } }
    val sinVoz by Voz.problema.collectAsState()
    val delServicio by ServicioRecepcion.problema.collectAsState()
    val problema = delServicio ?: remember(ahora) { if (abs(Reloj.desfase) > 5 * 60_000) "La fecha o la hora de este celular está mal. Corrígela en sus ajustes." else null }

    // Sin huecos entre elementos: cada uno trae su espacio, y el de las filas también responde al dedo.
    LazyColumn(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        item(key = "total") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Morado).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val (color, texto) = when {
                        conexion == ServicioRecepcion.Conexion.CONECTANDO -> Ambar to "Conectando…"
                        conexion == ServicioRecepcion.Conexion.SIN_CONEXION -> Ambar to "Sin conexión"
                        problema != null -> Ambar to "Hay algo que revisar"
                        else -> VerdeVivo to "Esperando pagos"
                    }
                    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                    Text(texto, Modifier.padding(start = 8.dp).weight(1f), color = Color.White, style = MaterialTheme.typography.labelLarge)
                    IconButton({ voz = !voz; a.voz = voz; if (!voz) Voz.de(c).silenciar() }) {
                        Icon(if (voz) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff, if (voz) "Apagar la voz" else "Encender la voz", tint = if (voz) Color.White else Ambar)
                    }
                    IconButton(abrirAjustes) { Icon(Icons.Rounded.Settings, "Ajustes", tint = Color.White) }
                }
                Text("Recibido hoy", Modifier.padding(top = 10.dp), color = Color.White.copy(.8f))
                Monto(Formato.soles(delDia.sumOf { it.centimos }), 42, Color.White)
                Text(if (delDia.size == 1) "1 pago" else "${delDia.size} pagos", color = Color.White.copy(.8f))
            }
        }
        item(key = "permisos") { Box(Modifier.padding(horizontal = 16.dp)) { Permisos(ocultarListos = true) } }
        (problema ?: sinVoz.takeIf { voz })?.let { item(key = "alerta") {
            Tarjeta(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), MaterialTheme.colorScheme.errorContainer) { Text(it, color = MaterialTheme.colorScheme.onErrorContainer) }
        } }
        item(key = "volumen") { SinVolumen(ahora, enTarjeta = true) }
        item(key = "filtros") {
            Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp)) {
                OutlinedTextField(buscar, { buscar = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar nombre, monto o código") }, singleLine = true, shape = RoundedCornerShape(14.dp),
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = if (buscar.isEmpty()) null else ({ IconButton({ buscar = "" }) { Icon(Icons.Rounded.Close, "Borrar búsqueda") } }),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = MaterialTheme.colorScheme.surface, focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant))
                FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "Hoy", 7 to "7 días", 30 to "30 días", 3650 to "Todo").forEach { (n, t) -> FilterChip(dias == n, { dias = n }, { Text(t) }) }
                }
            }
        }
        if (antes in 1 until desde && buscar.isBlank()) item(key = "antes") {
            OutlinedButton({ dias = if (antes >= Fecha.inicio(hoy.minusDays(6))) 7 else 3650 }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 48.dp)) { Text("Llegaron pagos de otros días. Verlos") }
        }
        if (leidos != null && lista.isEmpty()) item(key = "vacio") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (!buscar.isBlank()) "Ningún pago coincide" else if (dias == 1) "Hoy aún no hay pagos" else "Aún no hay pagos", fontWeight = FontWeight.SemiBold)
                Text(if (buscar.isBlank()) "Cuando te yapeen, el pago aparecerá aquí y " + (if (voz) "lo escucharás." else "sonará una campana.") else "Prueba con otro nombre o amplía los días.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        porDia.forEach { (dia, pagos) ->
            item(key = "dia$dia") { EncabezadoDia(dia, pagos) }
            items(pagos, key = { it.id }) { p -> Fila(p, ahora, p.id in dobles, Modifier.animateItem()) { abierto = p.id } }
        }
        item(key = "fin") { Spacer(Modifier.height(16.dp)) }
    }

    todos.firstOrNull { it.id == abierto }?.let { p ->
        ModalBottomSheet({ abierto = null }, containerColor = MaterialTheme.colorScheme.surface, sheetState = rememberModalBottomSheetState(true)) {
            Rebote.AlAbrir()
            Detalle(p, p.id in dobles) {
                runCatching { Datos.de(c).marcar(p.id, !p.listo) }.onFailure { Toast.makeText(c, "No hay espacio en el celular para guardarlo.", Toast.LENGTH_LONG).show() }
                abierto = null; Rebote.cambio()
            }
        }
    }
}

@Composable
private fun EncabezadoDia(d: LocalDate, pagos: List<Pago>) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 4.dp)) {
        Text(Fecha.nombreDia(d), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Text(Formato.soles(pagos.filter { it.tipo == Pago.PAGO }.sumOf { it.centimos }), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

private fun titulo(p: Pago) = when (p.tipo) { Pago.PRUEBA -> "Aviso de prueba"; Pago.OCULTO -> "Aviso que no se pudo leer"; else -> p.nombre ?: "Sin nombre" }

@Composable
private fun Fila(p: Pago, ahora: Long, doble: Boolean, modifier: Modifier, abrir: () -> Unit) {
    val reciente = ahora - p.hora < 3 * 60_000 && p.tipo == Pago.PAGO && !p.listo
    val toque = remember { MutableInteractionSource() }
    Surface(modifier.clickable(toque, null, onClick = abrir).padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).indication(toque, ripple()), RoundedCornerShape(16.dp),
        if (reciente) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
        val datos = @Composable { m: Modifier ->
            Column(m) {
                Text(titulo(p), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (p.tipo == Pago.OCULTO) Text(p.texto, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Text(Fecha.hora(p.hora) + if (ahora - p.hora < 3_600_000) " · ${Fecha.hace(p.hora, ahora)}" else "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (doble) Text("Posible repetido", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                if (p.listo) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.secondary)
                    Text(" Revisado", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                }
            }
        }
        val monto = @Composable {
            if (p.tipo == Pago.PAGO) Text(Formato.soles(p.centimos), fontWeight = FontWeight.Bold, fontSize = 20.sp, color = MaterialTheme.colorScheme.secondary)
            if (p.tipo == Pago.PAGO && p.codigo != null) Text("Código ${p.codigo}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
        // Con letra grande o pantalla angosta el monto va debajo: al lado dejaría el nombre sin sitio.
        if (LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 300) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { datos(Modifier); monto() }
        else Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { datos(Modifier.weight(1f).padding(end = 12.dp)); Column(horizontalAlignment = Alignment.End) { monto() } }
    }
}

@Composable
private fun Detalle(p: Pago, doble: Boolean, marcar: () -> Unit) = Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (p.tipo == Pago.PAGO) Monto(Formato.soles(p.centimos), 44, MaterialTheme.colorScheme.secondary)
    Text(titulo(p), style = MaterialTheme.typography.titleLarge)
    if (p.codigo != null) Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(16.dp)) {
            Text("Código de seguridad", color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(p.codigo, fontSize = 36.sp, lineHeight = 42.sp, letterSpacing = 6.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text("Debe ser igual al que muestra el cliente en su Yape.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
    if (doble) Text("Hay otro pago igual en los minutos anteriores. Compruébalo en la app de Yape.", color = MaterialTheme.colorScheme.error)
    Text("${Fecha.nombreDia(Fecha.dia(p.hora))}, ${Fecha.hora(p.hora)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(p.texto, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(marcar, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(if (p.listo) "Quitar revisado" else "Marcar como revisado") }
}
