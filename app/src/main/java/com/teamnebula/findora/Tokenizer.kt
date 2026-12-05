package com.teamnebula.findora
import org.json.JSONObject
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/** CLIP tokenizer built from the same vocab.json + merges.txt the Findora desktop app uses. Safe to call from several threads. */
class Tokenizer(vocabJson: InputStream, mergesTxt: InputStream) {
    private val enc = HashMap<String, Int>()
    private val rank = HashMap<String, Int>()
    private val b2u: Map<Int, Char>
    private val cache = ConcurrentHashMap<String, List<String>>()
    private val pat = Regex("<\\|startoftext\\|>|<\\|endoftext\\|>|'s|'t|'re|'ve|'m|'ll|'d|[\\p{L}]+|[\\p{N}]|[^\\s\\p{L}\\p{N}]+", RegexOption.IGNORE_CASE)

    init {
        val bs = ArrayList<Int>()
        for (i in 33..126) bs.add(i); for (i in 161..172) bs.add(i); for (i in 174..255) bs.add(i)
        val cs = ArrayList<Int>(bs); var n = 0
        for (b in 0..255) if (b !in bs) { bs.add(b); cs.add(256 + n); n++ }
        b2u = bs.indices.associate { bs[it] to cs[it].toChar() }
        val j = JSONObject(vocabJson.bufferedReader().readText())
        val keys = j.keys(); while (keys.hasNext()) { val k = keys.next(); enc[k] = j.getInt(k) }
        var i = 0
        mergesTxt.bufferedReader().readLines().drop(1).forEach { l -> if (l.isNotBlank()) { rank[l.trim()] = i; i++ } }
    }

    private fun bpe(tok: String): List<String> {
        cache[tok]?.let { return it }
        var w = tok.map { it.toString() }.toMutableList()
        w[w.size - 1] = w.last() + "</w>"
        while (w.size > 1) {
            var best = Int.MAX_VALUE; var f = ""; var s = ""
            for (i in 0 until w.size - 1) {
                val r = rank[w[i] + " " + w[i + 1]]
                if (r != null && r < best) { best = r; f = w[i]; s = w[i + 1] }
            }
            if (best == Int.MAX_VALUE) break
            val nw = ArrayList<String>(); var i = 0
            while (i < w.size) {
                if (i < w.size - 1 && w[i] == f && w[i + 1] == s) { nw.add(f + s); i += 2 } else { nw.add(w[i]); i++ }
            }
            w = nw
        }
        cache[tok] = w
        return w
    }

    /** Token ids with start/end markers, at most 77 long (no padding). */
    fun encode(text: String): IntArray {
        val t = text.trim().replace(Regex("\\s+"), " ").lowercase()
        val ids = ArrayList<Int>(); ids.add(49406)
        pat.findAll(t).forEach { m ->
            val u = m.value.toByteArray(Charsets.UTF_8).joinToString("") { b2u[it.toInt() and 255].toString() }
            bpe(u).forEach { ids.add(enc[it] ?: 49407) }
        }
        ids.add(49407)
        val out = ids.take(77).toIntArray()
        if (ids.size > 77) out[76] = 49407
        return out
    }
}
