package tv.cleanyour.core.flows

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tv.cleanyour.core.model.TvId
import tv.cleanyour.core.probe.StorageBreakdown
import tv.cleanyour.core.probe.StorageRead
import tv.cleanyour.core.probe.StorageVolume
import tv.cleanyour.core.probe.TvEntry
import tv.cleanyour.core.probe.TvFiles
import tv.cleanyour.core.probe.TvPath

// Upgrade Your TV 1.10.5: "Files on the TV". What uses the TV's space (its own measure, by kind and by app), and
// every folder and file of the storage the TV shares with its apps, and of a USB drive, to look through and
// delete. Folders are listed at once and measured after (du can take a few seconds on a big one). Deleting asks
// for the screen lock, as every change to the TV does; the folders the TV and its apps expect stay.
data class FilesState(
    val tvName: String = "",
    val loading: Boolean = true,
    val noTv: Boolean = false,
    val breakdown: StorageBreakdown? = null,
    val volumes: List<StorageVolume> = emptyList(),
    val path: TvPath = TvPath(TvPath.SHARED),
    val entries: List<TvEntry> = emptyList(),
    val sizes: Map<String, Long> = emptyMap(),
    val measuring: Boolean = false,
    val listing: Boolean = false,
    val askDelete: TvEntry? = null,
    val deleting: String? = null,
    val note: FilesNote? = null,
) {
    // Biggest first once measured, else folders first and by name.
    val shown: List<TvEntry> get() = if (sizes.isEmpty()) entries.sortedWith(compareBy({ !it.folder }, { it.name.lowercase() }))
        else entries.sortedByDescending { sizes[it.name] ?: it.size }
    fun sizeOf(e: TvEntry): Long? = sizes[e.name] ?: if (e.folder) null else e.size
}

sealed interface FilesNote {
    data class Deleted(val name: String, val bytes: Long?) : FilesNote
    data class DeleteFailed(val name: String) : FilesNote
    data object NoTv : FilesNote
}

sealed interface FilesIntent {
    data class Open(val name: String) : FilesIntent
    data object Up : FilesIntent
    data class Root(val root: String) : FilesIntent
    data object Refresh : FilesIntent
    data class AskDelete(val name: String) : FilesIntent
    data object ConfirmDelete : FilesIntent
    data object CancelDelete : FilesIntent
    data object DismissNote : FilesIntent
}

class FilesMachine(
    private val d: ManageDeps,
    scope: CoroutineScope,
    private val tvId: TvId,
) : Machine<FilesState, FilesIntent, ManageEffect>(FilesState(), scope) {

    private data class Update(val f: (FilesState) -> FilesState)
    private var listJob: Job? = null

    init { scope.launch { start() } }

    override fun reduce(state: FilesState, event: Any): FilesState = when (event) {
        is Update -> event.f(state)
        is FilesIntent.AskDelete -> if (state.deleting != null) state else state.copy(askDelete = state.entries.firstOrNull { it.name == event.name })
        FilesIntent.CancelDelete, FilesIntent.ConfirmDelete -> state.copy(askDelete = null)
        FilesIntent.DismissNote -> state.copy(note = null)
        else -> state
    }

    override fun handle(event: Any, before: FilesState, after: FilesState) {
        when (event) {
            is FilesIntent.Open -> before.entries.firstOrNull { it.name == event.name && it.folder }?.let { open(before.path.child(it.name)) }
            FilesIntent.Up -> before.path.parent()?.let { open(it) }
            is FilesIntent.Root -> runCatching { TvPath(event.root) }.getOrNull()?.let { open(it) }
            FilesIntent.Refresh -> open(before.path)
            FilesIntent.ConfirmDelete -> before.askDelete?.let { e -> scope.launch { delete(before.path, e, before.sizeOf(e)) } }
            else -> {}
        }
    }

    private val files get() = d.prober as? TvFiles

    private suspend fun session() = (d.access.session(tvId) as? AccessResult.Ok)?.session

    private suspend fun start() {
        val tv = d.tv(tvId)
        send(Update { it.copy(tvName = tv?.nickname.orEmpty()) })
        val s = session() ?: return send(Update { it.copy(loading = false, noTv = true) })
        val volumes = (d.prober as? StorageRead)?.let { q -> attempt { q.storage(s) }.getOrNull()?.volumes }.orEmpty()
        send(Update { it.copy(volumes = volumes) })
        open(TvPath(TvPath.SHARED))
        val b = files?.let { f -> attempt { f.breakdown(s) }.getOrNull() }
        send(Update { it.copy(breakdown = b, loading = false) })
    }

    private fun open(path: TvPath) {
        listJob?.cancel()
        send(Update { it.copy(path = path, entries = emptyList(), sizes = emptyMap(), listing = true, measuring = false) })
        listJob = scope.launch {
            val s = session() ?: return@launch send(Update { it.copy(listing = false, loading = false, noTv = true) })
            val f = files ?: return@launch send(Update { it.copy(listing = false) })
            val list = attempt { f.list(s, path) }.getOrNull().orEmpty()
            send(Update { it.copy(entries = list, listing = false, loading = false, measuring = list.any { e -> e.folder }) })
            if (list.any { it.folder }) {
                val sizes = attempt { f.sizes(s, path) }.getOrNull().orEmpty()
                send(Update { st -> if (st.path == path) st.copy(sizes = sizes, measuring = false) else st })
            }
        }
    }

    private suspend fun delete(path: TvPath, e: TvEntry, bytes: Long?) {
        val tv = d.tv(tvId) ?: return note(FilesNote.NoTv)
        val target = runCatching { path.child(e.name) }.getOrNull() ?: return note(FilesNote.DeleteFailed(e.name))
        if (target.kept) return note(FilesNote.DeleteFailed(e.name))
        d.gate.pass(tvId, tv.nickname) ?: return
        val s = session() ?: return note(FilesNote.NoTv)
        val f = files ?: return
        send(Update { it.copy(deleting = e.name) })
        val ok = attempt { f.remove(s, target) }.getOrNull() == true
        send(Update { it.copy(deleting = null) })
        note(if (ok) FilesNote.Deleted(e.name, bytes) else FilesNote.DeleteFailed(e.name))
        if (ok) {
            d.sessionEnd.touched(tvId)
            send(Update { st -> st.copy(entries = st.entries.filter { it.name != e.name }, sizes = st.sizes - e.name) })
        }
    }

    private fun note(n: FilesNote) { send(Update { it.copy(note = n) }) }
}
