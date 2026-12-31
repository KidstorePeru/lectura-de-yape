package pe.pagos

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.Normalizer
import java.time.LocalDate

private fun plano(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

/** Mismo nombre, monto y código en menos de 10 minutos: podría ser el mismo yapeo avisado dos veces. */
private fun repetidos(l: List<Pago>): Set<String> = l.filter { it.tipo == Pago.PAGO && it.codigo != null }
    .groupBy { Triple(it.nombre, it.centimos, it.codigo) }.values
    .flatMap { g -> g.sortedBy(Pago::hora).zipWithNext().filter { (a, b) -> b.hora - a.hora < 10 * 60_000 }.map { it.second.id } }.toSet()

@OptIn(ExperimentalMaterial3Api::class)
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

    val todos = remember(cambio, dias, hoy) { Datos.de(c).desde(Fecha.inicio(hoy.minusDays(dias - 1L))) }
    val dobles = remember(todos) { repetidos(todos) }
    val lista = remember(todos, buscar) {
        val q = plano(buscar.trim())
        if (q.isEmpty()) todos else todos.filter { q in plano(it.nombre.orEmpty()) || it.codigo == q || q in Formato.soles(it.centimos).replace(",", "") }
    }
    val delDia = todos.filter { it.tipo == Pago.PAGO && Fecha.dia(it.hora) == hoy }
    val callado = remember(ahora, cambio) { ServicioRecepcion.lectorCallado(a) }

    LazyColumn(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "total") {
            Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Morado).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val (color, texto) = when {
                        conexion == ServicioRecepcion.Conexion.CONECTANDO -> Ambar to "Conectando…"
                        conexion == ServicioRecepcion.Conexion.SIN_CONEXION -> Ambar to "Sin conexión"
                        !a.permisoLector || callado -> Ambar to "Revisa el otro celular"
                        else -> VerdeVivo to "Esperando pagos"
                    }
                    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                    Text(texto, Modifier.padding(start = 8.dp).weight(1f), color = Color.White, style = MaterialTheme.typography.labelLarge)
                    IconButton({ voz = !voz; a.voz = voz }) {
                        Icon(if (voz) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff, if (voz) "Apagar la voz" else "Encender la voz", tint = if (voz) Color.White else Ambar)
                    }
                    IconButton(abrirAjustes) { Icon(Icons.Rounded.Settings, "Ajustes", tint = Color.White) }
                }
                Text("Recibido hoy", Modifier.padding(top = 10.dp), color = Color.White.copy(.8f))
                Text(Formato.soles(delDia.sumOf { it.centimos }), color = Color.White, fontSize = 42.sp, lineHeight = 48.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(if (delDia.size == 1) "1 pago" else "${delDia.size} pagos", color = Color.White.copy(.8f))
            }
        }
        item(key = "permisos") { Box(Modifier.padding(horizontal = 16.dp)) { Permisos(ocultarListos = true) } }
        if (!a.permisoLector || callado) item(key = "alerta") {
            Tarjeta(Modifier.padding(horizontal = 16.dp), MaterialTheme.colorScheme.errorContainer) {
                Text("Podrían no estar llegando los pagos", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onErrorContainer)
                Text(if (!a.permisoLector) "El celular con Yape perdió el permiso para leer avisos. Abre Pagos Lector y actívalo."
                    else "El celular con Yape no da señales hace más de una hora. Revisa que esté encendido y con internet.", color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
        item(key = "filtros") {
            Column(Modifier.padding(horizontal = 16.dp)) {
                OutlinedTextField(buscar, { buscar = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar nombre, monto o código") }, singleLine = true, shape = RoundedCornerShape(14.dp),
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = if (buscar.isEmpty()) null else ({ IconButton({ buscar = "" }) { Icon(Icons.Rounded.Close, "Borrar búsqueda") } }),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = MaterialTheme.colorScheme.surface, focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant))
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "Hoy", 7 to "7 días", 30 to "30 días", 3650 to "Todo").forEach { (n, t) -> FilterChip(dias == n, { dias = n }, { Text(t) }) }
                }
            }
        }
        if (lista.isEmpty()) item(key = "vacio") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (buscar.isBlank()) "Aún no hay pagos" else "Ningún pago coincide", fontWeight = FontWeight.SemiBold)
                Text(if (buscar.isBlank()) "Cuando te yapeen, el pago aparecerá aquí y lo escucharás." else "Prueba con otro nombre o amplía los días.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        lista.groupBy { Fecha.dia(it.hora) }.forEach { (dia, pagos) ->
            item(key = "dia$dia") { EncabezadoDia(dia, pagos) }
            items(pagos, key = { it.id }) { p -> Fila(p, ahora, p.id in dobles, Modifier.animateItem()) { abierto = p.id } }
        }
        item(key = "fin") { Spacer(Modifier.height(16.dp)) }
    }

    todos.firstOrNull { it.id == abierto }?.let { p ->
        ModalBottomSheet({ abierto = null }, containerColor = MaterialTheme.colorScheme.surface, sheetState = rememberModalBottomSheetState(true)) {
            Detalle(p, p.id in dobles) { Datos.de(c).marcar(p.id, !p.listo); abierto = null }
        }
    }
}

@Composable
private fun EncabezadoDia(d: LocalDate, pagos: List<Pago>) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp)) {
        Text(Fecha.nombreDia(d), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Text(Formato.soles(pagos.filter { it.tipo == Pago.PAGO }.sumOf { it.centimos }), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

private fun titulo(p: Pago) = when (p.tipo) { Pago.PRUEBA -> "Aviso de prueba"; Pago.OCULTO -> "Aviso que no se pudo leer"; else -> p.nombre ?: "Sin nombre" }

@Composable
private fun Fila(p: Pago, ahora: Long, doble: Boolean, modifier: Modifier, abrir: () -> Unit) {
    val reciente = ahora - p.hora < 3 * 60_000 && p.tipo == Pago.PAGO && !p.listo
    Surface(modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = abrir), RoundedCornerShape(16.dp),
        if (reciente) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(titulo(p), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(Fecha.hora(p.hora) + if (ahora - p.hora < 3_600_000) " · ${Fecha.hace(p.hora, ahora)}" else "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (doble) Text("Posible repetido", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                if (p.listo) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.secondary)
                    Text(" Revisado", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                }
            }
            if (p.tipo == Pago.PAGO) Column(horizontalAlignment = Alignment.End) {
                Text(Formato.soles(p.centimos), fontWeight = FontWeight.Bold, fontSize = 20.sp, color = MaterialTheme.colorScheme.secondary)
                if (p.codigo != null) Text("Código ${p.codigo}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun Detalle(p: Pago, doble: Boolean, marcar: () -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (p.tipo == Pago.PAGO) Text(Formato.soles(p.centimos), fontSize = 44.sp, lineHeight = 50.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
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
