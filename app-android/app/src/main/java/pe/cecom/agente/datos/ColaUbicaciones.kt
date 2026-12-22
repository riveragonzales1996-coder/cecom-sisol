package pe.cecom.agente.datos

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import pe.cecom.agente.logica.Cola
import pe.cecom.agente.logica.Pendiente

/**
 * Lo que el envío necesita de la cola de ubicaciones: leerlas y quitar las que ya llegaron. Separado
 * para probar el envío sin la base de datos del celular (hallazgo 258).
 */
interface ColaDeEnvio {
    fun todas(): List<Pendiente>

    fun quitar(uuids: Collection<String>)
}

/**
 * Hallazgo 287: hace algo con la base del celular sin que su error (por ejemplo, almacenamiento
 * lleno) corte lo que viene después. Solo atrapa los errores de la base; los demás salen igual.
 *
 * @return false si la base no dejó hacerlo
 */
internal inline fun siLaBaseDeja(hacer: () -> Unit): Boolean = try {
    hacer()
    true
} catch (e: SQLiteException) {
    false
}

/**
 * Ubicaciones tomadas en el turno que todavía no llegaron al servidor (envío sin señal). Viven solo
 * en este celular, dentro del espacio privado de la app (sin copias en la nube), y se borran apenas
 * el servidor las recibe, al pasar un día, al quitar la cuenta o al no aceptar el aviso.
 *
 * Una sola por app ([de]): la pantalla y el envío usan la misma, así nunca se pisan.
 */
class ColaUbicaciones private constructor(contexto: Context) :
    SQLiteOpenHelper(contexto.applicationContext, ARCHIVO, null, 1), ColaDeEnvio {

    private val archivo: File = contexto.applicationContext.getDatabasePath(ARCHIVO)

    companion object {
        private const val ARCHIVO = "cola_ubicaciones.db"

        @Volatile private var unica: ColaUbicaciones? = null

        fun de(c: Context): ColaUbicaciones =
            unica ?: synchronized(this) { unica ?: ColaUbicaciones(c).also { unica = it } }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        // Lo que se borra se sobrescribe con ceros (no queda rastro de ubicaciones en el archivo).
        db.rawQuery("PRAGMA secure_delete = ON", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE pendiente (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uuid TEXT NOT NULL UNIQUE,
                latitud REAL NOT NULL,
                longitud REAL NOT NULL,
                precision_m REAL NOT NULL,
                bateria INTEGER,
                hora_celular_ms INTEGER NOT NULL,
                reloj_interno_ms INTEGER NOT NULL,
                arranque INTEGER,
                secuencia INTEGER NOT NULL,
                simulada INTEGER NOT NULL,
                proveedor TEXT
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, antes: Int, ahora: Int) {
        // Versión 1: nada que migrar todavía.
    }

    @Synchronized
    fun agregar(p: Pendiente) {
        val valores = ContentValues().apply {
            put("uuid", p.uuid)
            put("latitud", p.latitud)
            put("longitud", p.longitud)
            put("precision_m", p.precision)
            if (p.bateria != null) put("bateria", p.bateria) else putNull("bateria")
            put("hora_celular_ms", p.horaCelularMs)
            put("reloj_interno_ms", p.relojInternoMs)
            if (p.arranque != null) put("arranque", p.arranque) else putNull("arranque")
            put("secuencia", p.secuencia)
            put("simulada", if (p.simulada) 1 else 0)
            if (p.proveedor != null) put("proveedor", p.proveedor) else putNull("proveedor")
        }
        val db = writableDatabase
        db.insertWithOnConflict("pendiente", null, valores, SQLiteDatabase.CONFLICT_IGNORE)
        // Con demasiadas guardadas (días sin señal), se descartan las más antiguas.
        db.execSQL(
            "DELETE FROM pendiente WHERE id NOT IN (SELECT id FROM pendiente ORDER BY id DESC LIMIT ?)",
            arrayOf<Any>(Cola.MAXIMO_GUARDADAS),
        )
    }

    /**
     * Todas las guardadas (como máximo [Cola.MAXIMO_GUARDADAS]). Hallazgo 287: si la base no se deja
     * abrir ni leer (celular sin nada de espacio), ninguna por ahora: antes ese error cerraba la
     * pantalla o cortaba la vuelta. No se borra nada: salen cuando la base vuelva a responder.
     */
    @Synchronized
    override fun todas(): List<Pendiente> {
        val lista = mutableListOf<Pendiente>()
        siLaBaseDeja {
            readableDatabase.query("pendiente", null, null, null, null, null, "id").use { c ->
                while (c.moveToNext()) lista.add(leer(c))
            }
        }
        return lista
    }

    /** Cuántas hay guardadas; 0 si la base no se deja leer, igual que [todas]. */
    @Synchronized
    fun cuantas(): Int {
        var cuantas = 0
        siLaBaseDeja {
            readableDatabase.rawQuery("SELECT count(*) FROM pendiente", null).use { c ->
                if (c.moveToFirst()) cuantas = c.getInt(0)
            }
        }
        return cuantas
    }

    /** Quita las que el servidor ya recibió (o descartó, o que ya no conviene enviar). */
    @Synchronized
    override fun quitar(uuids: Collection<String>) {
        if (uuids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (uuid in uuids) db.delete("pendiente", "uuid = ?", arrayOf(uuid))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Borra todas (regla 8). Hallazgo 287: con el almacenamiento lleno la base puede no dejar borrar.
     * Antes ese error cortaba lo que venía después: detener el envío y borrar el registro. Ahora, si
     * no deja, se borra su archivo entero, que no necesita espacio libre.
     */
    @Synchronized
    fun vaciar() {
        if (siLaBaseDeja { writableDatabase.delete("pendiente", null, null) }) return
        siLaBaseDeja { close() }
        SQLiteDatabase.deleteDatabase(archivo)
    }

    private fun leer(c: Cursor): Pendiente {
        val iBateria = c.getColumnIndexOrThrow("bateria")
        val iArranque = c.getColumnIndexOrThrow("arranque")
        val iProveedor = c.getColumnIndexOrThrow("proveedor")
        return Pendiente(
            uuid = c.getString(c.getColumnIndexOrThrow("uuid")),
            latitud = c.getDouble(c.getColumnIndexOrThrow("latitud")),
            longitud = c.getDouble(c.getColumnIndexOrThrow("longitud")),
            precision = c.getDouble(c.getColumnIndexOrThrow("precision_m")),
            bateria = if (c.isNull(iBateria)) null else c.getInt(iBateria),
            horaCelularMs = c.getLong(c.getColumnIndexOrThrow("hora_celular_ms")),
            relojInternoMs = c.getLong(c.getColumnIndexOrThrow("reloj_interno_ms")),
            arranque = if (c.isNull(iArranque)) null else c.getInt(iArranque),
            secuencia = c.getInt(c.getColumnIndexOrThrow("secuencia")),
            simulada = c.getInt(c.getColumnIndexOrThrow("simulada")) == 1,
            proveedor = if (c.isNull(iProveedor)) null else c.getString(iProveedor),
        )
    }
}
