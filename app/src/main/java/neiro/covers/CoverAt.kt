package neiro.covers

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import okhttp3.Call
import okhttp3.Headers
import okhttp3.HttpUrl
import tachiyomi.core.common.util.system.ImageUtil
import java.io.IOException

/** The picture at [link], for a series' own cover. Throws when there is none. */
suspend fun Call.Factory.coverAt(
    link: HttpUrl,
    headers: Headers = refererOf(link),
    isImage: (ByteArray) -> Boolean = { bytes -> ImageUtil.findImageType { bytes.inputStream() } != null },
): ByteArray = newCall(GET(link, headers)).awaitSuccess().use { response ->
    val source = response.body.source()
    if (source.request(MOST_BYTES + 1)) throw IOException("Too large")
    source.readByteArray().also { if (!isImage(it)) throw IOException("Not an image") }
}

/** Many sites give their pictures only to pages of their own. */
private fun refererOf(link: HttpUrl) = Headers.headersOf("Referer", "${link.scheme}://${link.host}/")

/** More than any cover has. */
private const val MOST_BYTES = 32L * 1024 * 1024
