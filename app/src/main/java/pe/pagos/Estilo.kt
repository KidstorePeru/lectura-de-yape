package pe.pagos

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
    val t by produceState(System.currentTimeMillis()) { while (true) { delay(cadaMs); value = System.currentTimeMillis() } }
    return t
}

object Fecha {
    private val ES = Locale("es", "PE")
    private val HORA = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val DIA = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", ES)
    fun dia(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    fun hora(ms: Long): String = HORA.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())).lowercase()
    fun inicio(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    fun nombreDia(d: LocalDate): String = when (d) {
        LocalDate.now() -> "Hoy"
        LocalDate.now().minusDays(1) -> "Ayer"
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
        runCatching { c.startActivity(i) }.onFailure { c.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}
