/** Stream web backups without keeping embedded sticker thumbnails in DataStore. */
package vn.tuivoz.app.data.preferences

import android.util.JsonReader
import android.util.JsonToken
import java.io.FilterInputStream
import java.io.InputStream
import kotlinx.serialization.json.*
import vn.tuivoz.app.data.stickers.StickerAlbum
import vn.tuivoz.app.data.stickers.StickerState

internal object BackupDocument {
    fun read(input: InputStream): (PrivateBackup) -> PrivateBackup {
        val bounded = object : FilterInputStream(input) {
            var remaining = 128 * 1024 * 1024
            override fun read(buffer: ByteArray, off: Int, len: Int): Int {
                val count = super.read(buffer, off, len)
                if (count > 0) remaining -= count
                require(remaining >= 0) { "Tệp vượt quá 128 MiB." }
                return count
            }
        }
        val root = JsonReader(bounded.reader()).use { reader ->
            val document = CompactReader(reader).value(0).jsonObject
            require(reader.peek() == JsonToken.END_DOCUMENT)
            document
        }
        val app = root["app"]?.jsonPrimitive?.content
        if (app == "tuivoz-android") {
            require("settings" in root && "stickers" in root && "filters" in root)
            val backup = PreferencesCodec.decode(root.toString())
            return { backup }
        }
        val web = app == "voz-web"
        require(web || (app == null && "albums" in root))
        if (web) require(root["version"]?.jsonPrimitive?.content in setOf("1", "1.2"))
        fun links(rows: JsonArray) = rows.map {
            if (it is JsonObject) it.getValue("url").jsonPrimitive.content else it.jsonPrimitive.content
        }.distinct()
        val albums = root["albums"]?.jsonArray.orEmpty().mapIndexed { index, element ->
            val album = element.jsonObject
            StickerAlbum(album["id"]?.jsonPrimitive?.content ?: "album-$index",
                album.getValue("name").jsonPrimitive.content, links(album.getValue("images").jsonArray))
        }
        val recent = root["recent"]?.jsonArray?.let(::links).orEmpty()
        val stickers = StickerState(albums, recent)
        if (!web) return { it.copy(stickers = stickers) }
        val settings = root.toMutableMap()
        settings["theme"] = JsonPrimitive(when (val theme = root["theme"]?.jsonPrimitive?.content) {
            "catppuccin-mocha" -> "mocha"
            "auto", null -> "system"
            else -> theme
        })
        settings["navShortcuts"] = JsonArray(root["navShortcuts"]?.jsonArray.orEmpty().mapNotNull {
            val item = it.jsonObject
            val url = item.getValue("url").jsonPrimitive
            if (!url.content.startsWith('/')) null else JsonObject(mapOf("name" to item.getValue("name"), "path" to url))
        })
        val filters = JsonArray(root["filters"]?.jsonArray.orEmpty().map { rule ->
            val value = rule as? JsonObject ?: return@map rule
            if (value["join"]?.jsonPrimitive?.content == "custom") {
                JsonObject(value + ("join" to JsonPrimitive("legacy")))
            } else value
        })
        val native = buildJsonObject {
            put("settings", JsonObject(settings - setOf("albums", "recent", "filters")))
            put("filters", filters)
            put("stickers", Json.encodeToJsonElement(StickerState.serializer(), stickers))
        }
        val backup = PreferencesCodec.decode(native.toString())
        return { backup }
    }

    private class CompactReader(val reader: JsonReader) {
        private var remaining = 4_000_000
        private fun charge(size: Int) {
            remaining -= size
            require(remaining >= 0) { "Tệp vượt quá 4 MB sau khi bỏ ảnh nhúng." }
        }
        fun value(depth: Int): JsonElement {
            require(depth <= 24)
            charge(1)
            return when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> buildJsonObject {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val name = reader.nextName()
                        charge(name.length)
                        if (name in setOf("base64", "preview", "deleteUrl")) reader.skipValue()
                        else require(put(name, value(depth + 1)) == null)
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> buildJsonArray {
                    reader.beginArray()
                    var count = 0
                    while (reader.hasNext()) {
                        require(++count <= 1000)
                        add(value(depth + 1))
                    }
                    reader.endArray()
                }
                JsonToken.NULL -> { reader.nextNull(); JsonNull }
                JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
                JsonToken.NUMBER -> JsonPrimitive(reader.nextLong())
                JsonToken.STRING -> JsonPrimitive(reader.nextString().also { charge(it.length) })
                else -> error("JSON không hợp lệ.")
            }
        }
    }
}
