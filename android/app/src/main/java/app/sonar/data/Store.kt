package app.sonar.data

import android.content.Context
import app.sonar.model.Playlist
import app.sonar.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class NavidromeLogin(val url: String, val user: String, val token: String, val salt: String)

@Serializable
data class Settings(
    val navidrome: NavidromeLogin? = null,
    val autoUpdate: Boolean = true,
    val skipVersion: String = "",
    val accounts: Map<String, String> = emptyMap(),   // токены и cookie входа в сервисы
    val pcLink: String = "",                          // ссылка пульта ПК (с ключом) — для синхронизации
    val lastSync: Long = 0,
)

/** Лайки, история и настройки — JSON-файлы в памяти приложения. */
object Store {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private lateinit var dir: File

    private val _likes = MutableStateFlow<List<Track>>(emptyList())
    val likes: StateFlow<List<Track>> = _likes
    private val _history = MutableStateFlow<List<Track>>(emptyList())
    val history: StateFlow<List<Track>> = _history
    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings
    private val _look = MutableStateFlow(LookSettings())
    val look: StateFlow<LookSettings> = _look
    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists

    fun init(context: Context) {
        dir = context.filesDir
        _likes.value = readList("likes.json")
        _history.value = readList("history.json")
        _settings.value = runCatching { json.decodeFromString(Settings.serializer(), File(dir, "settings.json").readText()) }
            .getOrDefault(Settings())
        _playlists.value = runCatching {
            json.decodeFromString(ListSerializer(Playlist.serializer()), File(dir, "playlists.json").readText())
        }.getOrDefault(emptyList())
        _look.value = runCatching { json.decodeFromString(LookSettings.serializer(), File(dir, "look.json").readText()) }
            .getOrDefault(LookSettings())
    }

    private fun readList(name: String): List<Track> = runCatching {
        json.decodeFromString(ListSerializer(Track.serializer()), File(dir, name).readText())
    }.getOrDefault(emptyList())

    private fun writeList(name: String, list: List<Track>) {
        runCatching { File(dir, name).writeText(json.encodeToString(ListSerializer(Track.serializer()), list)) }
    }

    fun isLiked(track: Track) = _likes.value.any { it.norm == track.norm }

    fun toggleLike(track: Track) {
        val now = _likes.value
        _likes.value = if (isLiked(track)) now.filterNot { it.norm == track.norm } else listOf(track) + now
        writeList("likes.json", _likes.value)
    }

    /** Синхронизация: лайки — объединение, свои первыми. */
    fun mergeLikes(other: List<Track>) {
        val seen = _likes.value.map { it.norm }.toMutableSet()
        _likes.value = _likes.value + other.filter { seen.add(it.norm) }
        writeList("likes.json", _likes.value)
    }

    // ---------- плейлисты ----------

    private fun savePlaylists(list: List<Playlist>) {
        _playlists.value = list
        runCatching { File(dir, "playlists.json").writeText(json.encodeToString(ListSerializer(Playlist.serializer()), list)) }
    }

    fun playlist(id: String) = _playlists.value.firstOrNull { it.id == id }

    fun createPlaylist(title: String): String {
        val id = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
        savePlaylists(listOf(Playlist(id, title.trim().ifBlank { "Новый плейлист" })) + _playlists.value)
        return id
    }

    fun renamePlaylist(id: String, title: String) {
        if (title.isBlank()) return
        savePlaylists(_playlists.value.map { if (it.id == id) it.copy(title = title.trim()) else it })
    }

    fun deletePlaylist(id: String) = savePlaylists(_playlists.value.filterNot { it.id == id })

    /** false — трек уже в плейлисте. */
    fun addToPlaylist(id: String, track: Track): Boolean {
        val p = playlist(id) ?: return false
        if (p.tracks.any { it.norm == track.norm }) return false
        savePlaylists(_playlists.value.map { if (it.id == id) it.copy(tracks = it.tracks + track) else it })
        return true
    }

    fun removeFromPlaylist(id: String, index: Int) =
        savePlaylists(_playlists.value.map { if (it.id == id && index in it.tracks.indices) it.copy(tracks = it.tracks.filterIndexed { i, _ -> i != index }) else it })

    /** Синхронизация: плейлисты сводятся по id, затем по названию; треки — объединение. */
    fun mergePlaylists(other: List<Playlist>) {
        val result = _playlists.value.toMutableList()
        for (p in other) {
            val i = result.indexOfFirst { it.id == p.id }.takeIf { it >= 0 }
                ?: result.indexOfFirst { it.title.equals(p.title, ignoreCase = true) }.takeIf { it >= 0 }
            if (i == null) { result += p; continue }
            val mine = result[i]
            val seen = mine.tracks.map { it.norm }.toMutableSet()
            result[i] = mine.copy(tracks = mine.tracks + p.tracks.filter { seen.add(it.norm) })
        }
        savePlaylists(result)
    }

    fun addHistory(track: Track) {
        _history.value = (listOf(track) + _history.value.filterNot { it.key == track.key }).take(200)
        writeList("history.json", _history.value)
    }

    fun updateSettings(change: (Settings) -> Settings) {
        _settings.value = change(_settings.value)
        runCatching { File(dir, "settings.json").writeText(json.encodeToString(Settings.serializer(), _settings.value)) }
    }

    fun updateLook(change: (LookSettings) -> LookSettings) {
        _look.value = change(_look.value)
        runCatching { File(dir, "look.json").writeText(json.encodeToString(LookSettings.serializer(), _look.value)) }
    }
}
