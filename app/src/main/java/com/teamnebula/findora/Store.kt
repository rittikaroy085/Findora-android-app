package com.teamnebula.findora
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.MediaStore
import java.nio.ByteBuffer
import java.nio.ByteOrder

const val DIM = 512
/** Tag of the image model that produced embeddings saved by builds made before model tagging existed. */
const val LEGACY_MODEL_TAG = "xenova-b32-image-int8"

class Entry(val mediaId: Long, val type: Int, val tMs: Long, val emb: FloatArray)

/** type: 0 = photo, 1 = video */
fun uriOf(id: Long, type: Int): Uri = ContentUris.withAppendedId(
    if (type == 1) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

/** Local SQLite store. Tables `items` and `done` keep their original layout, so existing indexes survive updates. */
class Store(ctx: Context) : SQLiteOpenHelper(ctx, "findora.db", null, 2) {
    init { setWriteAheadLoggingEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE items(id INTEGER PRIMARY KEY AUTOINCREMENT,media_id INTEGER NOT NULL,type INTEGER NOT NULL,t_ms INTEGER NOT NULL,emb BLOB NOT NULL)")
        db.execSQL("CREATE TABLE done(media_id INTEGER PRIMARY KEY)")
        extras(db)
    }

    private fun extras(db: SQLiteDatabase) {
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS ux_items ON items(media_id,t_ms)")
        db.execSQL("CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY,v TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS fail(media_id INTEGER PRIMARY KEY,n INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) {
            db.execSQL("DELETE FROM items WHERE id NOT IN (SELECT MIN(id) FROM items GROUP BY media_id,t_ms)")
            extras(db)
            db.execSQL("INSERT OR IGNORE INTO meta(k,v) VALUES('model_tag','$LEGACY_MODEL_TAG')")
        }
    }

    fun getMeta(k: String): String? = readableDatabase.rawQuery("SELECT v FROM meta WHERE k=?", arrayOf(k)).use { if (it.moveToFirst()) it.getString(0) else null }
    fun setMeta(k: String, v: String) { writableDatabase.execSQL("INSERT OR REPLACE INTO meta(k,v) VALUES(?,?)", arrayOf<Any>(k, v)) }

    /** Saves all rows of one photo/video and marks it done in a single transaction: all or nothing. */
    fun commit(mediaId: Long, rows: List<Entry>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (e in rows) {
                val bb = ByteBuffer.allocate(e.emb.size * 4).order(ByteOrder.LITTLE_ENDIAN); bb.asFloatBuffer().put(e.emb)
                db.insertWithOnConflict("items", null, ContentValues().apply {
                    put("media_id", e.mediaId); put("type", e.type); put("t_ms", e.tMs); put("emb", bb.array()) }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.insertWithOnConflict("done", null, ContentValues().apply { put("media_id", mediaId) }, SQLiteDatabase.CONFLICT_IGNORE)
            db.delete("fail", "media_id=?", arrayOf("$mediaId"))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Counts a failed attempt for this item and returns how many failures it now has. */
    fun recordFailure(id: Long): Int {
        val db = writableDatabase
        db.execSQL("INSERT OR IGNORE INTO fail(media_id,n) VALUES(?,0)", arrayOf<Any>(id))
        db.execSQL("UPDATE fail SET n=n+1 WHERE media_id=?", arrayOf<Any>(id))
        return db.rawQuery("SELECT n FROM fail WHERE media_id=?", arrayOf("$id")).use { if (it.moveToFirst()) it.getInt(0) else 1 }
    }

    fun markDone(id: Long) { writableDatabase.insertWithOnConflict("done", null, ContentValues().apply { put("media_id", id) }, SQLiteDatabase.CONFLICT_IGNORE) }

    fun doneIds(): Set<Long> = readableDatabase.rawQuery("SELECT media_id FROM done", null).use { c ->
        val s = HashSet<Long>(); while (c.moveToNext()) s.add(c.getLong(0)); s }

    fun prune(keep: Set<Long>): Int {
        val gone = doneIds().filter { it !in keep }
        if (gone.isEmpty()) return 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (g in gone) { for (t in arrayOf("items", "done", "fail")) db.delete(t, "media_id=?", arrayOf("$g")) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return gone.size
    }

    fun wipe() {
        val db = writableDatabase
        db.beginTransaction()
        try { for (t in arrayOf("items", "done", "fail")) db.execSQL("DELETE FROM $t"); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }

    /** Streams saved embeddings in insertion order without holding the whole table in a list. */
    fun forEachBatch(size: Int, f: (List<Entry>) -> Unit) {
        readableDatabase.rawQuery("SELECT media_id,type,t_ms,emb FROM items ORDER BY id", null).use { c ->
            var l = ArrayList<Entry>(size)
            while (c.moveToNext()) {
                val b = c.getBlob(3); if (b.size != DIM * 4) continue
                val fl = FloatArray(DIM); ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(fl)
                l.add(Entry(c.getLong(0), c.getInt(1), c.getLong(2), fl))
                if (l.size >= size) { f(l); l = ArrayList(size) }
            }
            if (l.isNotEmpty()) f(l)
        }
    }
}
