package com.novel.book.app.engine

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Cover/color helpers. Remote Unsplash fallbacks removed — empty coverUrl means
 * the Compose UI shows a local gradient + monogram (instant, offline).
 */
object Covers {

    /** Preserve the extension's image policy across search, library storage and reloads. */
    fun resolveExtensionCover(rawUrl: String, baseUrl: String, policy: String): String {
        val raw = rawUrl.trim()
        if (raw.startsWith("data:image/", ignoreCase = true)) return raw
        if (raw.isBlank()) return ""
        val resolved = baseUrl.toHttpUrlOrNull()?.resolve(raw) ?: raw.toHttpUrlOrNull() ?: return ""
        if (resolved.username.isNotEmpty() || resolved.password.isNotEmpty()) return ""
        val explicitPolicy = policy.trim().lowercase()
        if (explicitPolicy != "origin" && explicitPolicy != "no-referrer") return resolved.toString()
        val retained = resolved.fragment.orEmpty().split('&')
            .filter { it.isNotBlank() && !it.startsWith("referrerpolicy=") }
        return resolved.newBuilder()
            .fragment((retained + "referrerpolicy=$explicitPolicy").joinToString("&"))
            .build().toString()
    }

    fun mangaDexOriginalCover(imageUrl: String): String? {
        val image = imageUrl.toHttpUrlOrNull()?.takeIf {
            it.host == "uploads.mangadex.org" && it.encodedPath.startsWith("/covers/")
        } ?: return null
        val path = image.encodedPath.removeSuffix(".256.jpg").removeSuffix(".512.jpg")
        if (path == image.encodedPath) return null
        return image.newBuilder().encodedPath(path).build().toString()
    }

    fun coverReferer(imageUrl: String, bookUrl: String?): String? {
        val image = imageUrl.toHttpUrlOrNull() ?: return null
        val policy = image.fragment.orEmpty().split('&')
            .firstOrNull { it.startsWith("referrerpolicy=") }
            ?.substringAfter('=')
        if (policy == "no-referrer" || (policy == null && image.host == "uploads.mangadex.org")) return null
        val book = bookUrl?.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
        if (policy == "origin" && book != null) {
            return book.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()
        }
        if (book != null) return book.newBuilder().fragment(null).build().toString()
        if (image.host == "truyennet.org" || image.host.endsWith(".truyennet.org")) {
            return "https://truyennet.org/"
        }
        return null
    }

    val FALLBACK_COLORS = listOf(
        "#8b5cf6", "#14b8a6", "#f43f5e", "#eab308",
        "#ec4899", "#3b82f6", "#10b981", "#f97316"
    )

    private fun hash(text: String): Long {
        var h = 0L
        for (ch in text) {
            h = (ch.code.toLong() + ((h shl 5) - h)) and 0xFFFFFFFFL
        }
        return h
    }

    /** No remote fallback — UI paints gradient locally. */
    fun coverFor(name: String): String = ""
    fun colorFor(name: String): String = FALLBACK_COLORS[(hash(name) % FALLBACK_COLORS.size).toInt()]

    private fun str(el: JsonElement?): String? =
        if (el == null || el is JsonNull) null else (el as? JsonPrimitive)?.contentOrNull

    fun ensureCover(item: MutableMap<String, JsonElement>) {
        val name = str(item["title"]) ?: str(item["folder"]) ?: str(item["id"]) ?: ""
        // Keep existing remote cover if present; otherwise leave blank for local gradient.
        if (str(item["coverUrl"]).isNullOrEmpty()) item["coverUrl"] = JsonPrimitive("")
        if (str(item["color"]).isNullOrEmpty()) item["color"] = JsonPrimitive(colorFor(name))
    }
}
