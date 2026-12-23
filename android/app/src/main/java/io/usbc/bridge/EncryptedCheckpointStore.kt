package io.usbc.bridge

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.usbc.core.CheckpointBlockCipher
import io.usbc.core.ReadOnlySource
import io.usbc.core.ScanSession
import io.usbc.core.MetadataCatalog
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Un único checkpoint opcional, privado del dispositivo. Nunca almacena cuerpos de archivos. */
private class EncryptedRecordStore(context: Context, private val databaseName: String, private val keyAlias: String) {
    private val app = context.applicationContext
    private class Db(context: Context, name: String) : SQLiteOpenHelper(context, name, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE snapshot (id INTEGER PRIMARY KEY CHECK(id=1), generation TEXT NOT NULL, chunks INTEGER NOT NULL, created_ms INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE chunk (ordinal INTEGER PRIMARY KEY, iv BLOB NOT NULL, ciphertext BLOB NOT NULL)")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            throw IllegalStateException("Checkpoint schema migration required")
        }
    }
    companion object {
        private const val CHUNK = CheckpointBlockCipher.BLOCK_BYTES
        private const val MAX_CHUNKS = 512 // 64 MiB de formato en claro, no límite de RAM total.
        private const val TTL_MS = 7L * 24 * 60 * 60 * 1000
        private val lock = Any()
        private fun keystore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        private fun key(create: Boolean, alias: String): SecretKey {
            val ks = keystore()
            (ks.getKey(alias, null) as? SecretKey)?.let { return it }
            require(create) { "Checkpoint key unavailable" }
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
        }
    }

    /** Reemplazo atómico: si el proceso falla antes del commit se conserva el último checkpoint. */
    fun save(write: (OutputStream) -> Unit) = synchronized(lock) {
        val secret = key(true, keyAlias); val generation = UUID.randomUUID().toString()
        val helper = Db(app, databaseName)
        try {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                db.delete("chunk", null, null); db.delete("snapshot", null, null)
                val writer = ChunkWriter(db, secret, generation)
                try {
                    write(writer); writer.finish()
                    db.insertOrThrow("snapshot", null, ContentValues().apply {
                        put("id", 1); put("generation", generation); put("chunks", writer.ordinal)
                        put("created_ms", System.currentTimeMillis())
                    })
                    db.setTransactionSuccessful()
                } finally { writer.wipe() }
            } finally { db.endTransaction() }
        } finally { helper.close() }
    }

    /** No conserva el permiso Android: el usuario ha de seleccionar el mismo árbol otra vez. */
    fun <T> restore(read: (InputStream) -> T): T? = synchronized(lock) {
        if (!app.getDatabasePath(databaseName).exists()) return@synchronized null
        val helper = Db(app, databaseName)
        try {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                val meta = db.query("snapshot", arrayOf("generation", "chunks", "created_ms"),
                    "id=1", null, null, null, null).use { c ->
                    if (c.moveToFirst()) Triple(c.getString(0), c.getInt(1), c.getLong(2)) else null
                }
                if (meta == null) { db.setTransactionSuccessful(); return@synchronized null }
                val (generation, count, created) = meta
                val age = System.currentTimeMillis() - created
                if (age !in 0..TTL_MS) {
                    // Caducidad aplicada al intentar restaurar. No se inicia trabajo de fondo.
                    db.delete("chunk", null, null); db.delete("snapshot", null, null)
                    keystore().deleteEntry(keyAlias); db.setTransactionSuccessful()
                    return@synchronized null
                }
                require(generation.length == 36 && count in 1..MAX_CHUNKS)
                val result = ChunkReader(db, key(false, keyAlias), generation, count).use { reader ->
                    read(reader)
                }
                db.setTransactionSuccessful()
                result
            } finally { db.endTransaction() }
        } finally { helper.close() }
    }

    /** Borra la clave y la base de datos. No promete sobrescritura física de memoria flash. */
    fun clear() = synchronized(lock) {
        keystore().deleteEntry(keyAlias)
        if (app.getDatabasePath(databaseName).exists()) check(app.deleteDatabase(databaseName)) { "Checkpoint database could not be removed" }
        Unit
    }

    private class ChunkWriter(private val db: SQLiteDatabase, private val key: SecretKey,
                              private val generation: String) : OutputStream() {
        private val data = ByteArray(CHUNK)
        private var used = 0
        var ordinal = 0; private set
        override fun write(b: Int) { if (used == CHUNK) emit(); data[used++] = b.toByte() }
        override fun write(b: ByteArray, off: Int, len: Int) {
            require(off >= 0 && len >= 0 && off <= b.size - len)
            var index = off; var left = len
            while (left > 0) {
                if (used == CHUNK) emit()
                val n = minOf(left, CHUNK - used)
                b.copyInto(data, used, index, index + n); used += n; index += n; left -= n
            }
        }
        private fun emit() {
            if (used == 0) return
            check(ordinal < MAX_CHUNKS) { "Checkpoint storage budget" }
            val sealed = CheckpointBlockCipher.seal(key, data, used, generation, ordinal)
            db.insertOrThrow("chunk", null, ContentValues().apply {
                put("ordinal", ordinal); put("iv", sealed.iv); put("ciphertext", sealed.ciphertext)
            })
            ordinal++; data.fill(0); used = 0
        }
        fun finish() { emit(); check(ordinal in 1..MAX_CHUNKS) }
        fun wipe() { data.fill(0); used = 0 }
    }

    private class ChunkReader(private val db: SQLiteDatabase, private val key: SecretKey,
                              private val generation: String, private val count: Int) : InputStream() {
        private var ordinal = 0
        private var data = ByteArray(0)
        private var index = 0
        private fun availableChunk(): Boolean {
            if (index < data.size) return true
            data.fill(0); data = ByteArray(0); index = 0
            if (ordinal >= count) return false
            val (iv, sealed) = db.query("chunk", arrayOf("iv", "ciphertext"), "ordinal=?",
                arrayOf(ordinal.toString()), null, null, null).use { c ->
                require(c.moveToFirst()) { "Missing checkpoint chunk" }
                Pair(c.getBlob(0), c.getBlob(1))
            }
            require(iv.size == 12 && sealed.size in 17..(CHUNK + 16))
            data = CheckpointBlockCipher.open(key, CheckpointBlockCipher.Sealed(iv, sealed), generation, ordinal)
            require(data.size in 1..CHUNK && (ordinal == count - 1 || data.size == CHUNK))
            ordinal++; return true
        }
        override fun read(): Int = if (availableChunk()) data[index++].toInt() and 255 else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            require(off >= 0 && len >= 0 && off <= b.size - len)
            if (len == 0) return 0
            if (!availableChunk()) return -1
            val n = minOf(len, data.size - index)
            data.copyInto(b, off, index, index + n); index += n; return n
        }
        override fun close() { data.fill(0); data = ByteArray(0); index = 0 }
    }
}

/** Mantiene la base y clave de v0.3 para permitir restauraciones anteriores. */
class EncryptedCheckpointStore(context: Context) {
    private val records = EncryptedRecordStore(context, "usbc_checkpoint_v1.db", "usbc_checkpoint_aes_v1")
    fun save(session: ScanSession) = records.save(session::writeCheckpoint)
    fun restore(source: ReadOnlySource) = records.restore { ScanSession.restoreCheckpoint(source, it) }
    fun clear() = records.clear()
}

/** Catálogo opcional independiente; borrar el checkpoint no elimina el catálogo. */
class EncryptedCatalogStore(context: Context) {
    private val records = EncryptedRecordStore(context, "usbc_catalog_v1.db", "usbc_catalog_aes_v1")
    fun save(catalog: MetadataCatalog) = records.save(catalog::writeTo)
    fun restore(source: ReadOnlySource) = records.restore { MetadataCatalog.readFrom(source, it) }
    fun clear() = records.clear()
}
