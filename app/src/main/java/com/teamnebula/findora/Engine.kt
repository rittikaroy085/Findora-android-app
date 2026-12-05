package com.teamnebula.findora
import android.app.Application
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean

/** Append-only in-memory copy of all embeddings in flat arrays. Readers use an immutable snapshot; no copying per batch. */
class VecIndex {
    class Snap(val n: Int, val ids: LongArray, val types: ByteArray, val ts: LongArray, val emb: FloatArray)
    private val empty = Snap(0, LongArray(0), ByteArray(0), LongArray(0), FloatArray(0))
    @Volatile var snap: Snap = empty
        private set

    @Synchronized fun append(batch: List<Entry>) {
        if (batch.isEmpty()) return
        val s = snap; val need = s.n + batch.size
        var ids = s.ids; var ty = s.types; var ts = s.ts; var em = s.emb
        if (need > ids.size) {
            val cap = maxOf(1024, need + need / 2)
            ids = ids.copyOf(cap); ty = ty.copyOf(cap); ts = ts.copyOf(cap); em = em.copyOf(cap * DIM)
        }
        var i = s.n
        for (e in batch) { ids[i] = e.mediaId; ty[i] = e.type.toByte(); ts[i] = e.tMs; System.arraycopy(e.emb, 0, em, i * DIM, DIM); i++ }
        snap = Snap(need, ids, ty, ts, em)
    }

    @Synchronized fun clear() { snap = empty }
}

data class EState(val ready: Boolean = false, val done: Int = 0, val total: Int = 0, val version: Int = 0, val error: String? = null)

/** Shared by the screen and the background indexing service. */
object Engine {
    private var app: Application? = null
    @Synchronized fun init(a: Application) { if (app == null) app = a }
    private fun ctx(): Application = app ?: error("Engine not initialised")

    val index = VecIndex()
    val state = MutableStateFlow(EState())
    val store: Store by lazy { Store(ctx()) }
    @Volatile private var clipRef: Clip? = null
    @Volatile private var prepared = false
    private val running = AtomicBoolean(false)

    fun clipOrNull(): Clip? = if (prepared) clipRef else null

    fun modelTag(): String = try { ctx().assets.open("model_tag.txt").bufferedReader().use { it.readText().trim() } } catch (_: Throwable) { "dev" }

    /** Loads the model, checks that saved embeddings came from this model, and fills the in-memory index. Blocking. */
    @Synchronized fun prepare(): Clip {
        val existing = clipRef
        if (prepared && existing != null) return existing
        val tag = modelTag()
        val c = existing ?: Clip(ctx(), tag).also { clipRef = it }
        val saved = store.getMeta("model_tag")
        if (saved != null && saved != tag) { store.wipe(); index.clear() }
        if (saved != tag) store.setMeta("model_tag", tag)
        if (index.snap.n == 0) store.forEachBatch(512) { index.append(it) }
        prepared = true
        state.update { it.copy(ready = true, version = it.version + 1) }
        return c
    }

    suspend fun runIndex(onTick: (Int, Int) -> Unit) {
        if (!running.compareAndSet(false, true)) return
        try {
            val c = prepare()
            Indexer.run(ctx(), c, store, index,
                onProgress = { d, t -> state.update { s -> s.copy(done = d, total = t) }; onTick(d, t) },
                onBatch = { state.update { s -> s.copy(version = s.version + 1) } },
                onPruned = { index.clear(); store.forEachBatch(512) { b -> index.append(b) }; state.update { s -> s.copy(version = s.version + 1) } })
        } catch (e: CancellationException) { throw e
        } catch (e: Throwable) { state.update { it.copy(error = "Indexing stopped: ${e.message}") }
        } finally { running.set(false) }
    }
}
