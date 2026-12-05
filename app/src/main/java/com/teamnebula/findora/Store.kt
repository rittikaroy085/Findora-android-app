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

class Entry(val mediaId: Long, val type: Int, val tMs: Long, val emb: FloatArray)

/** type: 0 = photo, 1 = video */
fun uriOf(id: Long, type: Int): Uri = ContentUris.withAppendedId(
    if (type == 1) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

/** Local SQLite store: one embedding row per photo, and per sampled frame for videos. */
class Store(ctx: Context) : SQLiteOpenHelper(ctx, "findora.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE items(id INTEGER PRIMARY KEY AUTOINCREMENT,media_id INTEGER NOT NULL,type INTEGER NOT NULL,t_ms INTEGER NOT NULL,emb BLOB NOT NULL)")
        db.execSQL("CREATE TABLE done(media_id INTEGER PRIMARY KEY)")
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}

    fun add(mediaId: Long, type: Int, tMs: Long, emb: FloatArray) {
        val bb = ByteBuffer.allocate(emb.size * 4).order(ByteOrder.LITTLE_ENDIAN); bb.asFloatBuffer().put(emb)
        writableDatabase.insert("items", null, ContentValues().apply {
            put("media_id", mediaId); put("type", type); put("t_ms", tMs); put("emb", bb.array()) })
    }
    fun markDone(id: Long) { writableDatabase.insertWithOnConflict("done", null, ContentValues().apply { put("media_id", id) }, SQLiteDatabase.CONFLICT_IGNORE) }
    fun doneIds(): Set<Long> = readableDatabase.rawQuery("SELECT media_id FROM done", null).use { c ->
        val s = HashSet<Long>(); while (c.moveToNext()) s.add(c.getLong(0)); s }
    fun prune(existing: Set<Long>) {
        val gone = doneIds().filter { it !in existing }
        gone.forEach { writableDatabase.delete("items", "media_id=?", arrayOf("$it")); writableDatabase.delete("done", "media_id=?", arrayOf("$it")) }
    }
    fun loadAll(): List<Entry> = readableDatabase.rawQuery("SELECT media_id,type,t_ms,emb FROM items ORDER BY media_id DESC,t_ms ASC", null).use { c ->
        val l = ArrayList<Entry>()
        while (c.moveToNext()) {
            val b = c.getBlob(3); val f = FloatArray(b.size / 4)
            ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(f)
            l.add(Entry(c.getLong(0), c.getInt(1), c.getLong(2), f))
        }
        l
    }
}
