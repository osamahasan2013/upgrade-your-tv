package tv.cleanyour.core.probe

import tv.cleanyour.core.model.RawShell
import tv.cleanyour.core.model.ShellLine
import tv.cleanyour.core.session.TvSession

// Upgrade Your TV 1.10.5 (Files on the TV): what uses the TV's space, and every file and folder in the storage
// the TV shares with its apps (/sdcard: Download, Movies, Pictures, Android/data, ...) and on a USB drive, to look
// through and delete. An app's own private storage and the system are not reachable without root; their share
// shows in the breakdown, and an app's data is cleared from All apps.

// One entry of a folder: its name, folder or file, its size (a file's; a folder's when measured) and when changed.
data class TvEntry(val name: String, val folder: Boolean, val size: Long, val modifiedSeconds: Long)

// `dumpsys diskstats`: the TV's last measure of its storage by kind (bytes), and each app's size.
data class StorageBreakdown(
    val apps: Long?, val appData: Long?, val appCache: Long?, val photos: Long?, val videos: Long?, val audio: Long?,
    val downloads: Long?, val system: Long?, val other: Long?, val perApp: List<AppSize>,
) {
    data class AppSize(val pkg: String, val app: Long, val data: Long, val cache: Long) {
        val total: Long get() = app + data + cache
    }
}

interface TvFiles {
    suspend fun breakdown(session: TvSession): StorageBreakdown?
    suspend fun list(session: TvSession, path: TvPath): List<TvEntry>
    // Each child's size in bytes (folders measured with du); can take a while on a big folder.
    suspend fun sizes(session: TvSession, path: TvPath): Map<String, Long>
    // The file or folder (and everything in it) removed; true when it is gone.
    suspend fun remove(session: TvSession, path: TvPath): Boolean
}

// A place in the TV's shared storage: a root (/sdcard, or a USB drive /storage/XXXX-XXXX) and names under it,
// each one path segment the shell never reads (no quote, slash, backslash or control character).
data class TvPath(val root: String, val names: List<String> = emptyList()) {
    init {
        require(root == SHARED || USB.matches(root)) { "not a storage root: $root" }
        require(names.all { TvFilesLines.safeName(it) }) { "not a file name" }
    }
    val absolute: String get() = (listOf(root) + names).joinToString("/")
    val name: String get() = names.lastOrNull() ?: root
    fun child(n: String) = TvPath(root, names + n)
    fun parent(): TvPath? = if (names.isEmpty()) null else TvPath(root, names.dropLast(1))

    // Folders the TV and its apps expect to find: never removed themselves (what is inside them can be).
    val kept: Boolean get() = names.isEmpty() || (root == SHARED && (names.size == 1 && names[0] in KEPT_TOP ||
        names.size == 2 && names[0] == "Android" && names[1] in setOf("data", "obb", "media")))

    companion object {
        const val SHARED = "/sdcard"
        private val USB = Regex("^/storage/[A-Za-z0-9-]{1,40}$")
        private val KEPT_TOP = setOf("Android", "Download", "DCIM", "Movies", "Music", "Pictures", "Podcasts", "Ringtones",
            "Alarms", "Notifications", "Documents", "Audiobooks", "Recordings")
    }
}

@OptIn(RawShell::class)
object TvFilesLines {
    fun safeName(n: String): Boolean = ProbeScripts.isSafeDownloadName(n)

    private fun q(p: TvPath) = "'" + p.absolute + "'"

    // Every entry, hidden ones too: "type|size|modified|path" per line (toybox stat).
    fun list(p: TvPath) = ShellLine("stat -c '%F|%s|%Y|%n' ${q(p)}/* ${q(p)}/.[!.]* 2>/dev/null; true")
    fun sizes(p: TvPath) = ShellLine("du -sk ${q(p)}/* ${q(p)}/.[!.]* 2>/dev/null; true")
    fun remove(p: TvPath): ShellLine {
        require(!p.kept) { "refusing to remove ${p.absolute}" }
        return ShellLine("rm -rf -- ${q(p)} && [ ! -e ${q(p)} ]")
    }

    val BREAKDOWN = ShellLine("dumpsys diskstats 2>/dev/null | grep -E '^(App Size|App Data Size|App Cache Size|Photos Size|Videos Size|Audio Size|" +
        "Downloads Size|System Size|Other Size|Package Names|App Sizes|App Data Sizes|Cache Sizes):'; true")

    fun parseList(lines: Sequence<String>): List<TvEntry> = lines.mapNotNull { line ->
        val parts = line.split('|', limit = 4)
        if (parts.size < 4) return@mapNotNull null
        val name = parts[3].substringAfterLast('/')
        if (!safeName(name)) return@mapNotNull null
        val folder = parts[0].contains("directory")
        TvEntry(name, folder, parts[1].trim().toLongOrNull() ?: 0, parts[2].trim().toLongOrNull() ?: 0)
    }.toList()

    fun parseSizes(lines: Sequence<String>): Map<String, Long> = lines.mapNotNull { line ->
        val kb = line.substringBefore('\t').trim().toLongOrNull() ?: return@mapNotNull null
        val name = line.substringAfter('\t').substringAfterLast('/')
        if (name.isEmpty()) null else name to kb * 1024
    }.toMap()

    fun parseBreakdown(lines: Sequence<String>): StorageBreakdown? {
        val v = HashMap<String, String>()
        for (l in lines) { val k = l.substringBefore(':'); if (l.contains(':')) v[k] = l.substringAfter(':').trim() }
        if (v.isEmpty()) return null
        fun n(k: String) = v[k]?.toLongOrNull()
        fun longs(k: String) = v[k]?.trim('[', ']')?.split(',')?.map { it.trim().toLongOrNull() ?: 0L }.orEmpty()
        val names = v["Package Names"]?.trim('[', ']')?.split(',')?.map { it.trim().trim('"') }.orEmpty()
        val a = longs("App Sizes"); val d = longs("App Data Sizes"); val c = longs("Cache Sizes")
        val per = names.indices.map { i -> StorageBreakdown.AppSize(names[i], a.getOrElse(i) { 0 }, d.getOrElse(i) { 0 }, c.getOrElse(i) { 0 }) }
            .filter { it.pkg.isNotEmpty() }.sortedByDescending { it.total }
        return StorageBreakdown(n("App Size"), n("App Data Size"), n("App Cache Size"), n("Photos Size"), n("Videos Size"),
            n("Audio Size"), n("Downloads Size"), n("System Size"), n("Other Size"), per)
    }
}
