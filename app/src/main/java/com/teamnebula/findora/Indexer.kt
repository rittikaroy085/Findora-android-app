package com.teamnebula.findora
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import kotlinx.coroutines.yield

/** Walks the phone's whole gallery (MediaStore), newest first, and embeds anything not indexed yet. */
object Indexer {
    private class M(val id: Long, val type: Int)

    private fun media(ctx: Context): List<M> {
        val out = ArrayList<M>()
        val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE},${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"
        ctx.contentResolver.query(MediaStore.Files.getContentUri("external"),
            arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE), sel, null,
            "${MediaStore.Files.FileColumns.DATE_ADDED} DESC")?.use { c ->
            while (c.moveToNext()) out.add(M(c.getLong(0), if (c.getInt(1) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) 1 else 0))
        }
        return out
    }

    /** Like exif_transpose in the desktop app: turns sideways phone photos upright. */
    private fun upright(b: Bitmap, o: Int): Bitmap {
        val m = Matrix()
        when (o) {
            2 -> m.postScale(-1f, 1f)
            3 -> m.postRotate(180f)
            4 -> m.postScale(1f, -1f)
            5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            6 -> m.postRotate(90f)
            7 -> { m.postRotate(-90f); m.postScale(-1f, 1f) }
            8 -> m.postRotate(-90f)
            else -> return b
        }
        val rotated = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        if (rotated !== b) b.recycle()
        return rotated
    }

    private fun decode(ctx: Context, id: Long): Bitmap? {
        val uri = uriOf(id, 0)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1
        while (minOf(o.outWidth, o.outHeight) / (s * 2) >= 224) s *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = s }
        val b = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
        val ori = try { ctx.contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } ?: 1 } catch (_: Throwable) { 1 }
        return upright(b, ori)
    }

    private fun video(ctx: Context, clip: Clip, store: Store, m: M) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, uriOf(m.id, 1))
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val step = maxOf(5000L, dur / 12)
            val times = if (dur <= 0) listOf(0L) else (0 until 12).map { it * step }.filter { it < dur }
            for (t in times) {
                val b = r.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                store.add(m.id, 1, t, clip.embedImage(b)); b.recycle()
            }
        } finally { r.release() }
    }

    suspend fun run(ctx: Context, clip: Clip, store: Store, onProgress: (Int, Int) -> Unit, onBatch: () -> Unit) {
        val all = media(ctx)
        store.prune(all.map { it.id }.toSet())
        val done = store.doneIds()
        val todo = all.filter { it.id !in done }
        var n = all.size - todo.size
        onProgress(n, all.size)
        for (m in todo) {
            yield()
            try {
                if (m.type == 0) decode(ctx, m.id)?.let { store.add(m.id, 0, 0, clip.embedImage(it)); it.recycle() }
                else video(ctx, clip, store, m)
            } catch (_: Throwable) { }
            store.markDone(m.id); n++
            if (n % 10 == 0) onProgress(n, all.size)
            if (n % 40 == 0) onBatch()
        }
        onProgress(n, all.size)
    }
}
