package com.teamnebula.findora
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Below MIN_SCORE nothing is shown. Below WEAK_SCORE results are dimmed. On a real 154-photo test, absurd queries
 *  still scored 0.21-0.26, so a hard "no match" cutoff on score alone is unreliable; these are soft guides. */
const val MIN_SCORE = 0.18f
const val WEAK_SCORE = 0.22f

data class Hit(val mediaId: Long, val type: Int, val tMs: Long, val score: Float)
data class UI(val msg: String = "Preparing the on-device model…", val done: Int = 0, val total: Int = 0,
              val query: String = "", val filter: Int = -1, val results: List<Hit> = emptyList(), val error: String? = null)

class VM(app: Application) : AndroidViewModel(app) {
    val ui = MutableStateFlow(UI())
    private val store = Store(app)
    private var clip: Clip? = null
    private var index = emptyList<Entry>()
    private var started = false

    fun setQuery(q: String) { ui.update { it.copy(query = q) } }
    fun setFilter(f: Int) { ui.update { it.copy(filter = f) }; search() }

    fun start() {
        if (started) return; started = true
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val c = Clip(getApplication()); clip = c
                index = store.loadAll(); search()
                Indexer.run(getApplication(), c, store, { d, t -> ui.update { it.copy(done = d, total = t) } }, { index = store.loadAll(); search() })
                index = store.loadAll(); search()
            } catch (e: Throwable) { ui.update { it.copy(error = "Setup failed: ${e.message}") } }
        }
    }

    fun search() {
        val c = clip ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val s = ui.value
            val pool = if (s.filter < 0) index else index.filter { it.type == s.filter }
            if (s.query.isBlank()) {
                val seen = HashSet<Long>()
                val r = pool.filter { seen.add(it.mediaId) }.take(90).map { Hit(it.mediaId, it.type, it.tMs, 0f) }
                ui.update { it.copy(results = r, msg = if (index.isEmpty()) "Indexing your gallery. Results appear as photos are processed." else "Your gallery, newest first. Describe something to search.") }
                return@launch
            }
            val q = c.embedText(s.query)
            val ranked = pool.map { e -> var d = 0f; for (i in q.indices) d += q[i] * e.emb[i]; Hit(e.mediaId, e.type, e.tMs, d) }
                .groupBy { it.mediaId }.map { g -> g.value.maxBy { it.score } }.sortedByDescending { it.score }
            val good = ranked.filter { it.score >= MIN_SCORE }.take(90)
            val top = ranked.firstOrNull()?.score ?: 0f
            ui.update { it.copy(results = good, msg = if (good.isEmpty()) "Nothing here looks like that (best score ${"%.2f".format(top)}). Try rephrasing." else if (top < WEAK_SCORE) "Only weak matches (best ${"%.2f".format(top)}), shown dimmed. Good matches are usually 0.25 to 0.35." else "${good.size} matches, best first. Good matches are usually 0.25 to 0.35; the score ranks results, it is not a probability.") }
        }
    }
}
