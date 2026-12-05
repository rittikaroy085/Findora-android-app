package com.teamnebula.findora
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.sqrt

/** CLIP ViT-B/32 (Xenova ONNX export, same model as the Findora desktop app) on ONNX Runtime. */
class Clip(ctx: Context, private val tag: String) {
    private val env = OrtEnvironment.getEnvironment()
    private val opts = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(4)
        try {
            addXnnpack(mapOf("intra_op_num_threads" to "4"))
        } catch (_: Throwable) { }
    }
    private val img = env.createSession(copy(ctx, "image.onnx"), opts)
    private val txt = env.createSession(copy(ctx, "text.onnx"), opts)
    private val tok = Tokenizer(ctx.assets.open("vocab.json"), ctx.assets.open("merges.txt"))

    /** Copies the model out of the APK, and again whenever the APK ships a different model. */
    private fun copy(ctx: Context, name: String): String {
        val f = File(ctx.filesDir, name)
        val stamp = File(ctx.filesDir, "$name.stamp")
        val assetLen = try { ctx.assets.openFd(name).use { it.length } } catch (_: Throwable) { -1L }
        val want = "$tag:$assetLen"
        val ok = f.exists() && stamp.exists() && stamp.readText() == want && (assetLen < 0 || f.length() == assetLen)
        if (!ok) {
            f.delete(); stamp.delete()
            val tmp = File(ctx.filesDir, "$name.tmp")
            ctx.assets.open(name).use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            if (!tmp.renameTo(f)) throw IllegalStateException("Could not save the model file")
            stamp.writeText(want)
        }
        return f.absolutePath
    }

    private fun norm(v: FloatArray): FloatArray {
        var s = 0f; for (x in v) s += x * x
        val n = sqrt(s).coerceAtLeast(1e-8f)
        return FloatArray(v.size) { v[it] / n }
    }

    /** Same steps as CLIPImageProcessor: shortest side to 224, centre crop, CLIP mean/std. */
    private fun prep(b: Bitmap): FloatArray {
        val s = 224
        val w = if (b.width <= b.height) s else (s.toLong() * b.width / b.height).toInt().coerceAtLeast(s)
        val h = if (b.width <= b.height) (s.toLong() * b.height / b.width).toInt().coerceAtLeast(s) else s
        val r = Bitmap.createScaledBitmap(b, w, h, true)
        val px = IntArray(s * s); r.getPixels(px, 0, s, (w - s) / 2, (h - s) / 2, s, s)
        val m = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f); val d = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)
        val out = FloatArray(3 * s * s)
        for (i in px.indices) {
            val p = px[i]
            out[i] = (((p shr 16) and 255) / 255f - m[0]) / d[0]
            out[s * s + i] = (((p shr 8) and 255) / 255f - m[1]) / d[1]
            out[2 * s * s + i] = ((p and 255) / 255f - m[2]) / d[2]
        }
        if (r !== b) r.recycle()
        return out
    }

    @Suppress("UNCHECKED_CAST")
    fun embedImage(b: Bitmap): FloatArray =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(prep(b)), longArrayOf(1, 3, 224, 224)).use { t ->
            img.run(mapOf("pixel_values" to t), setOf("image_embeds")).use { norm((it[0].value as Array<FloatArray>)[0]) }
        }

    /** Mirrors findora_engine.embed_text: short queries are averaged over a few phrasings. */
    @Suppress("UNCHECKED_CAST")
    fun embedText(query: String): FloatArray {
        val q = query.trim(); val words = q.split(Regex("\\s+")).size
        val prompts = arrayListOf(q)
        if (words <= 4) {
            prompts.add("a photo of $q"); prompts.add("a picture of $q")
            if (words == 1) prompts.add("a photo of a $q")
        }
        val n = prompts.size
        val ids = LongArray(n * 77) { 49407L }; val mask = LongArray(n * 77)
        prompts.forEachIndexed { r, p -> val e = tok.encode(p); for (i in e.indices) { ids[r * 77 + i] = e[i].toLong(); mask[r * 77 + i] = 1L } }
        val shape = longArrayOf(n.toLong(), 77)
        val expected = txt.inputNames
        OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape).use { a ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(mask), shape).use { m ->
                val feed = buildMap {
                    if ("input_ids" in expected) put("input_ids", a)
                    if ("attention_mask" in expected) put("attention_mask", m)
                }
                txt.run(feed, setOf("text_embeds")).use { res ->
                    val rows = (res[0].value as Array<FloatArray>).map { norm(it) }
                    val mean = FloatArray(rows[0].size) { i -> rows.sumOf { it[i].toDouble() }.toFloat() / rows.size }
                    return norm(mean)
                }
            }
        }
    }
}
