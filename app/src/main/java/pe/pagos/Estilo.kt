package pe.pagos

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

val Morado = Color(0xFF4B1C71)
val Verde = Color(0xFF12805C)
val VerdeVivo = Color(0xFF5BE3B6)
val Ambar = Color(0xFFFFC46B)

private val Claro = lightColorScheme(
    primary = Morado, onPrimary = Color.White, primaryContainer = Color(0xFFEBDDF6), onPrimaryContainer = Color(0xFF2C0A49),
    secondary = Verde, onSecondary = Color.White, secondaryContainer = Color(0xFFD3F1E5), onSecondaryContainer = Color(0xFF053B29),
    background = Color(0xFFF6F4F8), onBackground = Color(0xFF1D1623), surface = Color.White, onSurface = Color(0xFF1D1623),
    surfaceVariant = Color(0xFFECE7F0), onSurfaceVariant = Color(0xFF61576B), outline = Color(0xFF8C8296), outlineVariant = Color(0xFFDDD5E3),
    error = Color(0xFFB3261E), errorContainer = Color(0xFFFFE9D6), onErrorContainer = Color(0xFF5A2D00),
    surfaceContainerLow = Color.White, surfaceContainerHigh = Color.White, surfaceContainer = Color.White)
private val Oscuro = darkColorScheme(
    primary = Color(0xFFD5B0F0), onPrimary = Color(0xFF34104F), primaryContainer = Color(0xFF47256A), onPrimaryContainer = Color(0xFFF0E0FB),
    secondary = Color(0xFF66D9B0), onSecondary = Color(0xFF00382A), secondaryContainer = Color(0xFF104A38), onSecondaryContainer = Color(0xFFC8F5E4),
    background = Color(0xFF141018), onBackground = Color(0xFFECE4F1), surface = Color(0xFF1F1925), onSurface = Color(0xFFECE4F1),
    surfaceVariant = Color(0xFF2D2535), onSurfaceVariant = Color(0xFFB9ADC3), outline = Color(0xFF8D8197), outlineVariant = Color(0xFF3B3244),
    errorContainer = Color(0xFF573104), onErrorContainer = Color(0xFFFFDDB8),
    surfaceContainerLow = Color(0xFF1F1925), surfaceContainerHigh = Color(0xFF29212F), surfaceContainer = Color(0xFF1F1925))

@Composable
fun Tema(contenido: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) Oscuro else Claro) { Surface(color = MaterialTheme.colorScheme.background, content = contenido) }

@Composable
fun Tarjeta(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surface, contenido: @Composable ColumnScope.() -> Unit) =
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(16.dp), color) { Column(Modifier.padding(16.dp), content = contenido) }

@Composable
fun Seccion(t: String) = Text(t, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Para comprobar de un vistazo si cada celular ya tiene la última versión. */
@Composable
fun Version() = Text("Versión ${BuildConfig.VERSION_NAME}", Modifier.fillMaxWidth().padding(vertical = 14.dp), textAlign = TextAlign.Center,
    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Con letra grande o un monto largo el número no se corta: se achica hasta que entra. */
@Composable
fun Monto(t: String, tamano: Int, color: Color) {
    val letra = LocalDensity.current.fontScale
    var escala by remember(t.length, letra) { mutableFloatStateOf(1f) }
    Text(t, color = color, fontSize = tamano.sp * escala, lineHeight = tamano.sp * escala * 1.15f, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
        onTextLayout = { if (it.hasVisualOverflow && escala > .3f) escala *= .92f })
}

/** Un paso de configuración: hecho (visto verde) o pendiente (con botón). */
@Composable
fun Paso(hecho: Boolean, icono: ImageVector, titulo: String, detalle: String, boton: String, alTocar: () -> Unit) = Tarjeta {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icono, null, tint = if (hecho) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(titulo, fontWeight = FontWeight.SemiBold)
            Text(if (hecho) "Listo" else detalle, style = MaterialTheme.typography.bodyMedium,
                color = if (hecho) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (!hecho) Button(alTocar, Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 48.dp)) { Text(boton) }
}

/** Hora actual que se refresca sola, para textos como "hace 2 min". */
@Composable
fun ahora(cadaMs: Long = 5_000): Long {
    val t by produceState(Reloj.ahora()) { while (true) { delay(cadaMs); value = Reloj.ahora() } }
    return t
}

/** Abre una pantalla de ajustes del celular. Algunas marcas quitan o renombran ciertas pantallas: entonces abre los ajustes y dice qué buscar. */
fun abrirAjustes(c: Context, buscar: String, vararg pantallas: Intent) {
    Rebote.cambio(1_000) // que un doble toque no la abra dos veces
    if (pantallas.any { runCatching { c.startActivity(it) }.isSuccess }) return
    runCatching { c.startActivity(Intent(Settings.ACTION_SETTINGS)) }
    Toast.makeText(c, "Busca: $buscar", Toast.LENGTH_LONG).show()
}

object Fecha {
    private val ES = Locale("es", "PE")
    /** Siempre la hora de Perú, aunque la zona horaria del celular esté mal. */
    private val ZONA = ZoneId.of("America/Lima")
    private val HORA = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val DIA = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", ES)
    fun dia(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZONA).toLocalDate()
    fun hora(ms: Long): String = HORA.format(Instant.ofEpochMilli(ms).atZone(ZONA)).lowercase()
    fun inicio(d: LocalDate) = d.atStartOfDay(ZONA).toInstant().toEpochMilli()
    fun nombreDia(d: LocalDate): String = when (d) {
        dia(Reloj.ahora()) -> "Hoy"
        dia(Reloj.ahora()).minusDays(1) -> "Ayer"
        else -> DIA.format(d).replaceFirstChar { it.uppercase() }
    }
    fun hace(ms: Long, ahora: Long): String {
        val s = ((ahora - ms) / 1000).coerceAtLeast(0)
        return when { s < 60 -> "hace un momento"; s < 3600 -> "hace ${s / 60} min"; s < 86400 -> "hace ${s / 3600} h"; else -> "hace ${s / 86400} d" }
    }
}

object Bateria {
    fun libre(c: Context) = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
    @SuppressLint("BatteryLife")
    fun pedir(c: Context) {
        val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}"))
        abrirAjustes(c, "Batería sin restricciones", i, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }
}
