package neiro.data.extension

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The icon each extension store names in its index (`Index.iconUrl`). */
object StoreIcons {
    /** [icon] as an absolute http(s) URL, relative ones against the index; null when missing or unusable. */
    fun resolve(icon: String?, indexUrl: String): String? {
        if (icon.isNullOrBlank()) return null
        val url = indexUrl.toHttpUrlOrNull()?.resolve(icon.trim()) ?: return null
        return url.toString()
    }
}
