package pe.pagos

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.DatabaseUtils
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/** [listo]: en el lector significa "enviado"; en el monitor, "revisado". */
data class Pago(
    val id: String, val tipo: String, val centimos: Long, val nombre: String?, val codigo: String?,
    val hora: Long, val texto: String, val listo: Boolean = false,
) {
    fun aJson(): String = JSONObject().put("id", id).put("tipo", tipo).put("centimos", centimos)
        .put("nombre", nombre).put("codigo", codigo).put("hora", hora).put("texto", texto.take(500).filterNot { it < ' ' && it != '\n' }).toString()

    companion object {
        const val PAGO = "pago"; const val PRUEBA = "prueba"
        /** No se pudo leer: Android ocultó el contenido o Yape usó otras palabras. */
        const val OCULTO = "oculto"
        /** Aviso de Yape que no es un pago; se queda en el celular lector y nunca se envía. */
        const val IGNORADO = "ignorado"
        const val LATIDO = "latido"

        fun deJson(o: JSONObject) = Pago(
            o.getString("id"), o.getString("tipo"), o.optLong("centimos"),
            o.optString("nombre").ifEmpty { null }, o.optString("codigo").ifEmpty { null },
            o.getLong("hora"), o.optString("texto"))
    }
}

class Datos private constructor(c: Context) : SQLiteOpenHelper(c, "pagos.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE pagos(id TEXT PRIMARY KEY, tipo TEXT NOT NULL, centimos INTEGER NOT NULL, nombre TEXT, codigo TEXT, hora INTEGER NOT NULL, texto TEXT NOT NULL, listo INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX por_hora ON pagos(hora)")
    }
    override fun onUpgrade(db: SQLiteDatabase, a: Int, b: Int) = Unit

    /** false si ese pago ya estaba guardado. */
    fun agregar(p: Pago): Boolean = agregar(listOf(p)).isNotEmpty()

    /** Guarda todos o ninguno y devuelve solo los que no estaban. Falla si el celular se quedó sin espacio. */
    fun agregar(l: List<Pago>): List<Pago> {
        val db = writableDatabase
        db.beginTransaction()
        val nuevos = try { l.filter { insertar(db, it) }.also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
        if (nuevos.isNotEmpty()) avisar()
        return nuevos
    }
    private fun insertar(db: SQLiteDatabase, p: Pago): Boolean {
        val v = ContentValues().apply {
            put("id", p.id); put("tipo", p.tipo); put("centimos", p.centimos); put("nombre", p.nombre)
            put("codigo", p.codigo); put("hora", p.hora); put("texto", p.texto); put("listo", if (p.listo) 1 else 0)
        }
        return db.insertWithOnConflict("pagos", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    /** Leer funciona aunque no quede espacio para guardar. */
    fun tiene(id: String) = runCatching { DatabaseUtils.longForQuery(readableDatabase, "SELECT COUNT(*) FROM pagos WHERE id=?", arrayOf(id)) > 0 }.getOrDefault(false)

    fun marcar(id: String, listo: Boolean) {
        writableDatabase.execSQL("UPDATE pagos SET listo=? WHERE id=?", arrayOf<Any>(if (listo) 1 else 0, id)); avisar()
    }

    fun pendientes() = lista("SELECT * FROM pagos WHERE listo=0 AND tipo<>'ignorado' ORDER BY hora")
    /** Ya hay otro aviso con el mismo texto (nombre, monto y código) a menos de 2 minutos. */
    fun hayIgual(id: String, texto: String, hora: Long) = runCatching {
        DatabaseUtils.longForQuery(readableDatabase, "SELECT COUNT(*) FROM pagos WHERE hora BETWEEN ? AND ? AND texto=? AND id<>?", arrayOf("${hora - 119_999}", "${hora + 119_999}", texto, id)) > 0
    }.getOrDefault(false)
    /** Cuántos faltan enviar, aunque ya no se vean en la lista. */
    fun porEnviar() = DatabaseUtils.longForQuery(readableDatabase, "SELECT COUNT(*) FROM pagos WHERE listo=0 AND tipo<>'ignorado'", null).toInt()
    fun desde(hora: Long) = lista("SELECT * FROM pagos WHERE hora>=? ORDER BY hora DESC, rowid DESC", hora.toString())
    fun recientes(n: Int) = lista("SELECT * FROM pagos ORDER BY hora DESC, rowid DESC LIMIT $n")

    private fun lista(sql: String, vararg a: String): List<Pago> = readableDatabase.rawQuery(sql, a).use { c ->
        buildList { while (c.moveToNext()) add(c.pago()) }
    }
    private fun Cursor.pago() = Pago(getString(0), getString(1), getLong(2), getString(3), getString(4), getLong(5), getString(6), getInt(7) == 1)

    companion object {
        /** Cambia cada vez que hay algo nuevo que mostrar. */
        val cambios = MutableStateFlow(0)
        fun avisar() = cambios.update { it + 1 }
        @Volatile private var unica: Datos? = null
        fun de(c: Context): Datos = unica ?: synchronized(this) { unica ?: Datos(c.applicationContext).also { unica = it } }
    }
}

/** Casi no queda espacio en el celular: los próximos pagos podrían no guardarse. Una vez avisado, se da por resuelto recién con el doble: si no, el aviso iría y vendría. */
fun sinEspacio(c: Context, yaAvisado: Boolean = false) = runCatching { c.filesDir.usableSpace < (if (yaAvisado) 100L else 50L) * 1024 * 1024 }.getOrDefault(false)

class Ajustes(c: Context) {
    private val p: SharedPreferences = c.applicationContext.getSharedPreferences("ajustes", Context.MODE_PRIVATE)
    var codigo: String? get() = p.getString("codigo", null); set(v) { p.edit().putString("codigo", v).commit() }
    /** Códigos que se reemplazaron y a cuyos celulares todavía falta decirles que ya no recibirán nada. */
    var anteriores: Set<String> get() = p.getStringSet("anteriores", null).orEmpty(); set(v) { p.edit().putStringSet("anteriores", v).commit() }
    /** Hora del servidor al vincular: lo que ya estaba ahí es historial, aunque sea de hace un minuto, y no se anuncia. */
    var vinculadoEn: Long get() = p.getLong("vinculadoEn", 0); set(v) = p.edit().putLong("vinculadoEn", v).apply()
    /** false = en Pagos Lector crearon un código nuevo y este celular quedó con el viejo. */
    var vinculado: Boolean get() = p.getBoolean("vinculado", true); set(v) = p.edit().putBoolean("vinculado", v).apply()
    var voz: Boolean get() = p.getBoolean("voz", true); set(v) = p.edit().putBoolean("voz", v).apply()
    var decirNombre: Boolean get() = p.getBoolean("nombre", true); set(v) = p.edit().putBoolean("nombre", v).apply()
    var decirCodigo: Boolean get() = p.getBoolean("decirCodigo", false); set(v) = p.edit().putBoolean("decirCodigo", v).apply()
    var repetir: Boolean get() = p.getBoolean("repetir", false); set(v) = p.edit().putBoolean("repetir", v).apply()
    /** Hora (s) del último mensaje recibido del servidor, para pedir solo lo que falta. */
    var ultimoMensaje: Long get() = p.getLong("ultimo", 0); set(v) = p.edit().putLong("ultimo", v).apply()
    var ultimoLatido: Long get() = p.getLong("latido", 0); set(v) = p.edit().putLong("latido", v).apply()
    /** Hora (s) de la última señal de vida y del último pago del otro celular: un pago posterior demuestra que ya recuperó el permiso. */
    var latidoEn: Long get() = p.getLong("latidoEn", 0); set(v) = p.edit().putLong("latidoEn", v).apply()
    var pagoEn: Long get() = p.getLong("pagoEn", 0); set(v) = p.edit().putLong("pagoEn", v).apply()
    val sinPermiso get() = !permisoLector && pagoEn <= latidoEn
    /** El más antiguo de los pagos que llegaron tarde y todavía no se han visto en la lista; 0 = ninguno. */
    var tardeDesde: Long get() = p.getLong("tardeDesde", 0); set(v) = p.edit().putLong("tardeDesde", v).apply()
    /** El último problema que sonó y sigue sin resolverse, y cuándo (tiempo de encendido). */
    var avisado: String? get() = p.getString("avisado", null); set(v) = p.edit().putString("avisado", v).apply()
    var avisadoEn: Long get() = p.getLong("avisadoEn", 0); set(v) = p.edit().putLong("avisadoEn", v).apply()
    var bateriaLector: Int get() = p.getInt("bateria", -1); set(v) = p.edit().putInt("bateria", v).apply()
    /** Cuánto adelanta (+) o atrasa (-) el reloj del celular con Yape, en ms. */
    var desfaseLector: Long get() = p.getLong("desfaseLector", 0); set(v) = p.edit().putLong("desfaseLector", v).apply()
    var permisoLector: Boolean get() = p.getBoolean("permisoLector", true); set(v) = p.edit().putBoolean("permisoLector", v).apply()
}
