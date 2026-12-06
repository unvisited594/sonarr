package app.sonar.services

import app.sonar.data.Store
import app.sonar.model.Playlist
import app.sonar.model.Track
import app.sonar.net.Http
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.concurrent.TimeUnit

/** Что играет на компьютере (из /api/state пульта). */
data class PcState(
    val playing: Boolean, val title: String?, val artist: String?, val cover: String?,
    val position: Long, val duration: Long, val volume: Int, val liked: Boolean,
)

/**
 * Связь с Sonar на компьютере через его «Пульт с телефона» (та же ссылка с ключом, что в QR-коде):
 * синхронизация лайков и плейлистов (/api/library) и управление плеером ПК (/api/state, /api/cmd).
 * Компьютер и телефон должны быть в одной Wi-Fi сети.
 */
object Pc {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = Http.client.newBuilder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    /** Короткие сообщения для полоски вверху экрана («Синхронизировано: +5 лайков»). */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice
    fun notify(text: String?) { _notice.value = text }

    /** Ссылка пульта годится: http(s)://адрес:порт/?k=ключ. Возвращает её в чистом виде. */
    fun normalize(link: String): String? {
        val t = link.trim()
        val uri = runCatching { URI(t) }.getOrNull() ?: return null
        if (uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank()) return null
        val key = Regex("""(?:^|&)k=([^&]+)""").find(uri.rawQuery ?: "")?.groupValues?.get(1) ?: return null
        val port = if (uri.port > 0) ":${uri.port}" else ""
        return "${uri.scheme}://${uri.host}$port/?k=$key"
    }

    private fun parts(): Pair<String, String>? {
        val link = normalize(Store.settings.value.pcLink) ?: return null
        val uri = URI(link)
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val key = Regex("""k=([^&]+)""").find(uri.rawQuery ?: "")?.groupValues?.get(1) ?: return null
        return "${uri.scheme}://${uri.host}$port" to key
    }

    val linked: Boolean get() = parts() != null

    private fun url(path: String): String {
        val (base, key) = parts() ?: throw IllegalStateException("Компьютер не подключён")
        return "$base$path?k=$key"
    }

    private fun exec(req: Request): String = client.newCall(req).execute().use { r ->
        if (r.code == 403) throw IllegalStateException("Ключ устарел: возьмите новую ссылку с компьютера")
        if (!r.isSuccessful) throw IllegalStateException("компьютер ответил ${r.code}")
        r.body?.string() ?: ""
    }

    // ---------- пульт ----------

    /** Блокирующий вызов. null — компьютер не отвечает. */
    fun state(): PcState? = runCatching {
        val o = json.parseToJsonElement(exec(Request.Builder().url(url("/api/state")).build())).jsonObject
        val t = o["track"] as? JsonObject
        val at = (o["at"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
        val playing = (o["playing"] as? JsonPrimitive)?.booleanOrNull == true
        var pos = (o["position"] as? JsonPrimitive)?.longOrNull ?: 0L
        if (playing && at > 0) pos += ((System.currentTimeMillis() / 1000.0 - at) * 1000).toLong().coerceIn(0, 5000)
        PcState(playing, t?.get("title").str(), t?.get("artist").str(), t?.get("cover").str()?.takeIf { it.startsWith("http") },
            pos, (o["duration"] as? JsonPrimitive)?.longOrNull ?: 0L, (o["volume"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
            (t?.get("liked") as? JsonPrimitive)?.booleanOrNull == true)
    }.getOrNull()

    /** Блокирующий вызов: toggle, next, prev, like, vol_up, vol_down, volume (value), seek (value, мс). */
    fun cmd(action: String, value: Long? = null) {
        val body = buildJsonObject { put("action", action); if (value != null) put("value", value) }.toString()
        exec(Request.Builder().url(url("/api/cmd")).post(body.toRequestBody("application/json".toMediaType())).build())
    }

    // ---------- синхронизация ----------

    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Трек телефона → запись ПК (у ПК для YouTube нужен id видео, для SoundCloud подойдёт ссылка). */
    private fun toPc(t: Track) = buildJsonObject {
        val vid = Regex("""[?&]v=([\w-]{11})""").find(t.url ?: t.id)?.groupValues?.get(1)
        put("id", when (t.serviceId) { "ytmusic" -> vid ?: t.id; "soundcloud" -> t.url ?: t.id; else -> t.id })
        put("title", t.title); put("artist", t.artist); put("duration_ms", t.durationMs)
        put("artwork_url", t.artworkUrl); put("service_id", t.serviceId)
        put("permalink", if (t.serviceId == "ytmusic" && vid != null) "https://music.youtube.com/watch?v=$vid" else t.url)
    }

    /** Запись ПК → трек телефона. null — такой трек телефон сыграть не сможет. */
    private fun fromPc(o: JsonObject): Track? {
        val sid = o["service_id"].str() ?: return null
        val id = o["id"]?.let { (it as? JsonPrimitive)?.content } ?: return null
        val title = o["title"].str() ?: return null
        val link = o["permalink"].str()
        val (tid, url) = when (sid) {
            "ytmusic" -> {
                val vid = Regex("""[?&]v=([\w-]{11})""").find(id)?.groupValues?.get(1) ?: id
                "https://www.youtube.com/watch?v=$vid".let { it to it }
            }
            "soundcloud" -> (link ?: id.takeIf { it.startsWith("http") } ?: return null).let { it to it }
            "yandex", "navidrome", "deezer", "spotify" -> id to link
            else -> return null
        }
        return Track(tid, title, o["artist"].str() ?: "", (o["duration_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
            o["artwork_url"].str(), sid, url)
    }

    /** Блокирующий вызов: отправить свои лайки и плейлисты, забрать объединённые. Возвращает итог для человека. */
    fun sync(): String {
        val likes = Store.likes.value
        val playlists = Store.playlists.value
        val body = buildJsonObject {
            putJsonArray("likes") { likes.forEach { add(toPc(it)) } }
            putJsonArray("playlists") {
                playlists.forEach { p ->
                    addJsonObject { put("id", p.id); put("title", p.title); putJsonArray("tracks") { p.tracks.forEach { add(toPc(it)) } } }
                }
            }
        }.toString()
        val text = exec(Request.Builder().url(url("/api/library")).post(body.toRequestBody("application/json".toMediaType())).build())
        val o = json.parseToJsonElement(text).jsonObject
        val beforeLikes = Store.likes.value.size
        val beforeTracks = Store.playlists.value.sumOf { it.tracks.size }
        Store.mergeLikes((o["likes"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::fromPc) } ?: emptyList())
        Store.mergePlaylists((o["playlists"] as? JsonArray)?.mapNotNull { el ->
            val p = el as? JsonObject ?: return@mapNotNull null
            val pid = p["id"].str() ?: return@mapNotNull null
            Playlist(pid, p["title"].str() ?: "Плейлист", (p["tracks"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::fromPc) } ?: emptyList())
        } ?: emptyList())
        Store.updateSettings { it.copy(lastSync = System.currentTimeMillis()) }
        val gotLikes = Store.likes.value.size - beforeLikes
        val gotTracks = Store.playlists.value.sumOf { it.tracks.size } - beforeTracks
        val sent = (o["added"] as? JsonObject)?.let {
            ((it["likes"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0) + ((it["playlist_tracks"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0)
        } ?: 0
        return if (gotLikes + gotTracks + sent == 0) "Всё уже совпадает с компьютером"
        else "Синхронизировано: с компьютера +${gotLikes + gotTracks}, на компьютер +$sent"
    }
}
