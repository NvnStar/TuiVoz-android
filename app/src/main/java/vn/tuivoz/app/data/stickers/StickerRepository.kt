/** Validated private sticker albums and bounded recent image URLs. */
package vn.tuivoz.app.data.stickers

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.net.URI

@Serializable data class StickerAlbum(val id: String, val name: String, val images: List<String>)
@Serializable data class StickerState(val albums: List<StickerAlbum> = emptyList(), val recent: List<String> = emptyList()) {
    fun withRecent(url: String): StickerState {
        require(StickerRepository.safeUrl(url))
        return copy(recent = (listOf(url) + recent.filterNot { it == url }).take(30))
    }

    fun withAlbum(album: StickerAlbum): StickerState {
        val index = albums.indexOfFirst { it.id == album.id }
        require(index >= 0 || albums.size < 100) { "Tối đa 100 album." }
        return copy(albums = if (index < 0) albums + album else albums.toMutableList().apply { set(index, album) })
    }
}

object StickerRepository {
        fun imgurAlbum(id: String, name: String, raw: String): StickerAlbum {
            require(id.matches(Regex("[A-Za-z0-9]{1,32}")) && name.trim().length in 1..60)
            val root = Json.parseToJsonElement(raw).jsonObject
            require((root["success"] as? JsonPrimitive)?.booleanOrNull == true) { "Album Imgur không tải được." }
            val images = (root["data"] as? JsonArray).orEmpty().asSequence().mapNotNull { element ->
                val row = element as? JsonObject ?: return@mapNotNull null
                val type = (row["type"] as? JsonPrimitive)?.contentOrNull
                if (type != null && !type.startsWith("image/")) return@mapNotNull null
                val link = (row["link"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                link.takeIf { safeUrl(it) && URI(it).host.equals("i.imgur.com", true) }
            }.distinct().take(500).toList()
            require(images.isNotEmpty()) { "Album không có ảnh an toàn." }
            return StickerAlbum(id, name.trim(), images)
        }
        fun smilieCodes(raw: String): Map<String, String> = buildMap {
            val rows = Json.parseToJsonElement(raw).jsonObject["smilies"] as? JsonArray ?: return@buildMap
            for (element in rows.take(500)) {
                val row = element as? JsonObject ?: continue
                val url = (row["image_url"] as? JsonPrimitive)?.contentOrNull?.takeIf(::safeUrl) ?: continue
                for (entry in (row["codes"] as? JsonArray).orEmpty().take(10)) {
                    val code = (entry as? JsonPrimitive)?.contentOrNull ?: continue
                    if (code.length in 2..64 && code.none(Char::isWhitespace)) put(code, url)
                }
            }
        }
        fun safeUrl(value: String): Boolean = runCatching {
            val uri = URI(value)
            value.length <= 2048 && uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
                '[' !in value && ']' !in value
        }.getOrDefault(false)
        fun validate(state: StickerState) {
            require(state.albums.size <= 100 && state.recent.size <= 30 && state.recent.all(::safeUrl))
            require(state.albums.map { it.id }.distinct().size == state.albums.size)
            state.albums.forEach { require(it.id.length in 1..100 && it.name.length in 1..120 && it.images.size <= 1000 && it.images.all(::safeUrl)) }
        }
}
