package com.teamnebula.findora
import android.app.Application
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/** Below MIN_SCORE nothing is shown; below WEAK_SCORE results are dimmed. Soft guides, not a "no match" guarantee. */
const val MIN_SCORE = 0.18f
const val WEAK_SCORE = 0.22f

val MOODS = listOf(
    "All" to "", "✨ Main Character" to "a selfie of a person", "📝 Study & Notes" to "handwritten study notes on a desk",
    "☕ Cafe & Food" to "coffee and food at a cafe", "🌅 Golden Hour" to "golden hour sunset glow",
    "🌙 Late Night" to "city lights at night", "🎉 Core Memories" to "friends celebrating together", "🐾 Pets" to "a cute pet cat or dog")
val SUGGESTIONS = listOf("Handwritten notes", "Beach sunset", "Birthday cake", "Magenta flower", "Mountain trek", "Pet portrait")
private val VIBES = listOf("golden hour aesthetic glow", "candid laughing with friends", "cozy coffee aesthetic", "neon night street lights",
    "mirror selfie outfit", "messy handwritten study notes", "sunset on the beach", "a cute dog being goofy")

data class Hit(val mediaId: Long, val type: Int, val tMs: Long, val score: Float)
data class Spot(val mediaId: Long, val type: Int, val tMs: Long, val date: String)
data class Upd(val available: Boolean = false, val busy: Boolean = false, val progress: Int = -1, val note: String? = null)
data class UI(val query: String = "", val filter: Int = -1, val mood: Int = 0, val results: List<Hit> = emptyList(),
              val msg: String = "", val error: String? = null, val similarOf: Long? = null,
              val spotlight: List<Spot> = emptyList(), val pinned: Set<Long> = emptySet(), val upd: Upd = Upd())

class VM(app: Application) : AndroidViewModel(app) {
    val ui = MutableStateFlow(UI())
    private val prefs = app.getSharedPreferences("findora", Context.MODE_PRIVATE)
    private val handler = CoroutineExceptionHandler { _, e -> ui.update { it.copy(error = "Something went wrong: ${e.message}") } }
    private var started = false
    private var job: Job? = null
    private var vibeI = Random.nextInt(VIBES.size)

    init { ui.update { it.copy(pinned = prefs.getStringSet("pins", emptySet())!!.mapNotNull { s -> s.toLongOrNull() }.toSet()) } }

    fun setQuery(q: String) { ui.update { it.copy(query = q, mood = -1, similarOf = null) } }
    fun setFilter(f: Int) { ui.update { it.copy(filter = f) }; search() }
    fun runQuery(q: String) { ui.update { it.copy(query = q, mood = -1, similarOf = null) }; search() }
    fun mood(i: Int) { ui.update { it.copy(query = MOODS[i].second, mood = i, similarOf = null) }; search() }
    fun vibe() {
        var n = Random.nextInt(VIBES.size); if (n == vibeI) n = (n + 1) % VIBES.size
        vibeI = n; runQuery(VIBES[n])
    }
    fun togglePin(id: Long) {
        val s = ui.value.pinned.toMutableSet(); if (!s.add(id)) s.remove(id)
        prefs.edit().putStringSet("pins", s.map { it.toString() }.toSet()).apply()
        ui.update { it.copy(pinned = s) }
    }

    fun start() {
        if (started) return; started = true
        Engine.init(getApplication())
        viewModelScope.launch(Dispatchers.Default + handler) {
            Engine.state.map { it.version }.distinctUntilChanged().collect { search(); loadSpotlight() }
        }
        viewModelScope.launch(Dispatchers.Default + handler) {
            try { Engine.prepare() } catch (e: Throwable) { ui.update { it.copy(error = "Setup failed: ${e.message}") }; return@launch }
            try {
                val app = getApplication<Application>()
                ContextCompat.startForegroundService(app, Intent(app, IndexService::class.java))
            } catch (_: Throwable) { Engine.runIndex { _, _ -> } }   // fallback: index while the app is open
        }
        viewModelScope.launch(Dispatchers.IO + handler) {
            val c = Updater.remoteCode()
            if (c != null && c > BuildConfig.BUILD_CODE) ui.update { it.copy(upd = Upd(available = true)) }
        }
    }

    fun installUpdate(ctx: Context) {
        if (ui.value.upd.busy) return
        ui.update { it.copy(upd = it.upd.copy(busy = true, progress = 0, note = null)) }
        viewModelScope.launch(Dispatchers.IO + handler) {
            try {
                val f = Updater.download(ctx) { p -> ui.update { it.copy(upd = it.upd.copy(progress = p)) } }
                val ok = withContext(Dispatchers.Main) { Updater.install(ctx, f) }
                ui.update { it.copy(upd = it.upd.copy(busy = false, note = if (ok) null else "Allow installs from Findora, then tap again.")) }
            } catch (e: Throwable) {
                ui.update { it.copy(upd = it.upd.copy(busy = false, note = "Update failed. Check your connection and try again.")) }
            }
        }
    }

    private suspend fun rank(s: VecIndex.Snap, q: FloatArray, filter: Int, exclude: Long): List<Hit> {
        val best = HashMap<Long, Hit>()
        for (i in 0 until s.n) {
            if ((i and 2047) == 0) kotlin.coroutines.coroutineContext.ensureActive()
            if (filter >= 0 && s.types[i].toInt() != filter) continue
            val id = s.ids[i]; if (id == exclude) continue
            var d = 0f; val o = i * DIM
            for (k in 0 until DIM) d += q[k] * s.emb[o + k]
            val cur = best[id]
            if (cur == null || d > cur.score) best[id] = Hit(id, s.types[i].toInt(), s.ts[i], d)
        }
        return best.values.sortedByDescending { it.score }
    }

    fun search() {
        job?.cancel()
        job = viewModelScope.launch(Dispatchers.Default + handler) {
            val clip = Engine.clipOrNull() ?: run { ui.update { it.copy(msg = "Loading the on-device AI…") }; return@launch }
            val s = ui.value; val snap = Engine.index.snap
            if (s.similarOf != null) return@launch
            if (s.query.isBlank()) {
                val first = HashMap<Long, Int>()
                for (i in 0 until snap.n) first.putIfAbsent(snap.ids[i], i)
                val r = first.entries.sortedByDescending { it.key }.take(90)
                    .filter { s.filter < 0 || snap.types[it.value].toInt() == s.filter }
                    .map { Hit(it.key, snap.types[it.value].toInt(), snap.ts[it.value], 0f) }
                kotlin.coroutines.coroutineContext.ensureActive()
                ui.update { it.copy(results = r, msg = if (snap.n == 0) "Indexing your gallery. Results appear as photos are processed." else "Your gallery, newest first. Describe something to search.") }
                return@launch
            }
            val q = clip.embedText(s.query)
            val ranked = rank(snap, q, s.filter, -1L)
            kotlin.coroutines.coroutineContext.ensureActive()
            val good = ranked.filter { it.score >= MIN_SCORE }.take(90)
            val top = ranked.firstOrNull()?.score ?: 0f
            val msg = if (good.isEmpty()) "Nothing here looks like that (best score ${"%.2f".format(top)}). Try rephrasing."
                else if (top < WEAK_SCORE) "Only weak matches (best ${"%.2f".format(top)}), shown dimmed. Good matches are usually 0.25 to 0.35."
                else "${good.size} matches, best first. Good matches are usually 0.25 to 0.35; the score ranks results, it is not a probability."
            ui.update { it.copy(results = good, msg = msg) }
        }
    }

    /** Photos that look like this one, using its saved embedding: no model run needed. */
    fun similar(h: Hit) {
        job?.cancel()
        ui.update { it.copy(query = "", mood = -1, similarOf = h.mediaId, msg = "Finding photos with a similar vibe…") }
        job = viewModelScope.launch(Dispatchers.Default + handler) {
            val s = Engine.index.snap
            var idx = -1
            for (i in 0 until s.n) if (s.ids[i] == h.mediaId && s.ts[i] == h.tMs) { idx = i; break }
            if (idx < 0) { ui.update { it.copy(msg = "That photo is not indexed yet.", similarOf = null) }; return@launch }
            val q = s.emb.copyOfRange(idx * DIM, (idx + 1) * DIM)
            val r = rank(s, q, ui.value.filter, h.mediaId).take(90)
            kotlin.coroutines.coroutineContext.ensureActive()
            ui.update { it.copy(results = r, msg = "Photos with a similar vibe, best first.") }
        }
    }

    fun clearSimilar() { ui.update { it.copy(similarOf = null, query = "") }; search() }

    private fun loadSpotlight() {
        if (ui.value.spotlight.isNotEmpty()) return
        val s = Engine.index.snap; if (s.n == 0) return
        val rnd = Random(System.currentTimeMillis()); val picks = LinkedHashMap<Long, Int>(); var tries = 0
        while (picks.size < 12 && tries < 300) { val i = rnd.nextInt(s.n); picks.putIfAbsent(s.ids[i], i); tries++ }
        val dates = HashMap<Long, String>()
        try {
            val sel = "${MediaStore.Files.FileColumns._ID} IN (${picks.keys.joinToString(",")})"
            getApplication<Application>().contentResolver.query(MediaStore.Files.getContentUri("external"),
                arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.DATE_ADDED), sel, null, null)?.use { c ->
                val f = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
                while (c.moveToNext()) dates[c.getLong(0)] = f.format(Date(c.getLong(1) * 1000))
            }
        } catch (_: Throwable) { }
        ui.update { it.copy(spotlight = picks.map { (id, i) -> Spot(id, s.types[i].toInt(), s.ts[i], dates[id] ?: "") }) }
    }
}
