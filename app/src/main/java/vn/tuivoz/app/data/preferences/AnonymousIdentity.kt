/** Resolves display-only identity camouflage without changing the active account. */
package vn.tuivoz.app.data.preferences

import vn.tuivoz.app.data.stickers.StickerRepository
import java.net.URI

object AnonymousIdentity {
    fun shouldShowReply(mode: String, hideReply: Boolean): Boolean = mode != "hide" || !hideReply

    fun displayName(mode: String, realName: String, mimicName: String): String = when (mode) {
        "hide" -> "Thành viên"
        "mimic" -> mimicName.trim().takeIf(String::isNotEmpty) ?: "Thành viên"
        else -> realName
    }

    fun safeAvatarUrl(value: String): String? = value.takeIf {
        StickerRepository.safeUrl(it) && runCatching { URI(it).scheme == "https" }.getOrDefault(false)
    }
}
