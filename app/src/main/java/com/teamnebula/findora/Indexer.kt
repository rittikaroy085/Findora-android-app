package com.teamnebula.findora
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.yield

/** Walks the phone's whole gallery (MediaStore), newest first, and embeds anything not indexed yet. */
object Indexer {
    private class M(val id: Long, val type: Int)
    private const val MAX_TRIES = 3

    /** Null means the query itself failed, which must never be read as "the gallery is empty". */
    private fun media(ctx: Context): List<M>? {
        return try {
            val out = ArrayList<M>()
            val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE},${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"
            val c = ctx.contentResolver.query(MediaStore.Files.getContentUri("external"),
                arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE), sel, null,
                "${MediaStore.Files.FileColumns.DATE_ADDED} DESC") ?: return null
            c.use { while (it.moveToNext()) out.add(M(it.getLong(0), if (it.getInt(1) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) 1 else 0)) }
            out
        } catch (_: Throwable) { null }
    }

    private fun fullAccess(ctx: Context): Boolean {
        fun has(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
        return if (Build.VERSION.SDK_INT >= 33) has(Manifest.permission.READ_MEDIA_IMAGES) && has(Manifest.permission.READ_MEDIA_VIDEO)
        else has(Manifest.permission.READ_EXTERNAL_STORAGE)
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

    private fun video(ctx: Context, clip: Clip, m: M, rows: MutableList<Entry>) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, uriOf(m.id, 1))
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val step = maxOf(5000L, dur / 12)
            val times = if (dur <= 0) listOf(0L) else (0 until 12).map { it * step }.filter { it < dur }
            for (t in times) {
                val b = r.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                try { rows.add(Entry(m.id, 1, t, clip.embedImage(b))) } finally { b.recycle() }
            }
        } finally { r.release() }
    }

    suspend fun run(ctx: Context, clip: Clip, store: Store, index: VecIndex,
                    onProgress: (Int, Int) -> Unit, onBatch: () -> Unit, onPruned: () -> Unit) {
        val all = media(ctx) ?: return
        val done = store.doneIds()
        // Only forget photos that disappeared when we are sure the list is trustworthy:
        // full access, and no more than half of what we know about would vanish.
        if (fullAccess(ctx) && done.isNotEmpty()) {
            val keep = all.map { it.id }.toSet()
            val gone = done.count { it !in keep }
            if (gone > 0 && gone <= done.size / 2) { store.prune(keep); onPruned() }
        }
        val done2 = store.doneIds()
        val todo = all.filter { it.id !in done2 }
        var n = all.size - todo.size
        onProgress(n, all.size)
        for (m in todo) {
            yield()
            try {
                val rows = ArrayList<Entry>()
                if (m.type == 0) {
                    val b = decode(ctx, m.id) ?: throw IllegalStateException("could not decode")
                    try { rows.add(Entry(m.id, 0, 0, clip.embedImage(b))) } finally { b.recycle() }
                } else video(ctx, clip, m, rows)
                store.commit(m.id, rows)   // rows + "done" saved together
                index.append(rows)
            } catch (e: CancellationException) { throw e
            } catch (_: Throwable) {
                // A failure may be temporary (low memory, file busy): retry on later runs, give up after MAX_TRIES.
                if (store.recordFailure(m.id) >= MAX_TRIES) store.markDone(m.id)
            }
            n++
            if (n % 10 == 0) onProgress(n, all.size)
            if (n % 40 == 0) onBatch()
        }
        onProgress(n, all.size)
        onBatch()
    }
}
