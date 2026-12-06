package app.sonar.model

import kotlinx.serialization.Serializable

/** Трек из любого сервиса. id уникален внутри сервиса, url — страница трека (для YouTube/SoundCloud). */
@Serializable
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long = 0,
    val artworkUrl: String? = null,
    val serviceId: String,
    val url: String? = null,
) {
    val key: String get() = "$serviceId:$id"

    /** Один и тот же трек с разных устройств: у YouTube — по id видео, у SoundCloud — по ссылке без хвоста. */
    val norm: String get() = when (serviceId) {
        "ytmusic" -> "ytmusic:" + (Regex("""[?&]v=([\w-]{11})""").find(id)?.groupValues?.get(1) ?: id)
        "soundcloud" -> "soundcloud:" + (url ?: id).substringBefore('?').trimEnd('/').lowercase()
        else -> key
    }
}

@Serializable
data class Playlist(
    val id: String,
    val title: String,
    val tracks: List<Track> = emptyList(),
)

/** Готовый к воспроизведению адрес потока и похожие треки (для бесконечной волны). */
data class Resolved(
    val streamUrl: String,
    val hls: Boolean = false,
    val related: List<Track> = emptyList(),
)
