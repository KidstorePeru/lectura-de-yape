package pe.pagos

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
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
        .put("nombre", nombre).put("codigo", codigo).put("hora", hora).put("texto", texto.take(500)).toString()

    companion object {
        const val PAGO = "pago"; const val PRUEBA = "prueba"
        /** Android ocultó el contenido del aviso. */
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
    fun agregar(p: Pago): Boolean {
        val v = ContentValues().apply {
            put("id", p.id); put("tipo", p.tipo); put("centimos", p.centimos); put("nombre", p.nombre)
            put("codigo", p.codigo); put("hora", p.hora); put("texto", p.texto); put("listo", if (p.listo) 1 else 0)
        }
        val nuevo = writableDatabase.insertWithOnConflict("pagos", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L
        if (nuevo) avisar()
        return nuevo
    }

    fun marcar(id: String, listo: Boolean) {
        writableDatabase.execSQL("UPDATE pagos SET listo=? WHERE id=?", arrayOf<Any>(if (listo) 1 else 0, id)); avisar()
    }

    fun pendientes() = lista("SELECT * FROM pagos WHERE listo=0 AND tipo<>'ignorado' ORDER BY hora")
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

class Ajustes(c: Context) {
    private val p: SharedPreferences = c.applicationContext.getSharedPreferences("ajustes", Context.MODE_PRIVATE)
    var codigo: String? get() = p.getString("codigo", null); set(v) = p.edit().putString("codigo", v).apply()
    var voz: Boolean get() = p.getBoolean("voz", true); set(v) = p.edit().putBoolean("voz", v).apply()
    var decirNombre: Boolean get() = p.getBoolean("nombre", true); set(v) = p.edit().putBoolean("nombre", v).apply()
    var decirCodigo: Boolean get() = p.getBoolean("decirCodigo", false); set(v) = p.edit().putBoolean("decirCodigo", v).apply()
    var repetir: Boolean get() = p.getBoolean("repetir", false); set(v) = p.edit().putBoolean("repetir", v).apply()
    /** Hora (s) del último mensaje recibido del servidor, para pedir solo lo que falta. */
    var ultimoMensaje: Long get() = p.getLong("ultimo", 0); set(v) = p.edit().putLong("ultimo", v).apply()
    var ultimoLatido: Long get() = p.getLong("latido", 0); set(v) = p.edit().putLong("latido", v).apply()
    var bateriaLector: Int get() = p.getInt("bateria", -1); set(v) = p.edit().putInt("bateria", v).apply()
    var permisoLector: Boolean get() = p.getBoolean("permisoLector", true); set(v) = p.edit().putBoolean("permisoLector", v).apply()
}
