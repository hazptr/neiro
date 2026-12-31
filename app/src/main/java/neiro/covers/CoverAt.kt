package neiro.covers

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import okhttp3.Call
import okhttp3.Headers
import okhttp3.HttpUrl
import okio.BufferedSource
import tachiyomi.core.common.util.system.ImageUtil
import java.io.IOException

/** The picture at [link], for a series' own cover. Throws when there is none. */
suspend fun Call.Factory.coverAt(
    link: HttpUrl,
    headers: Headers = refererOf(link),
    isImage: (ByteArray) -> Boolean = { bytes -> ImageUtil.findImageType { bytes.inputStream() } != null },
): ByteArray = newCall(GET(link, headers)).awaitSuccess().use { response ->
    response.body.source().readPicture().also { if (!isImage(it)) throw IOException("Not an image") }
}

/** All of it, which has to fit into memory. Throws when it is more than a picture has. */
internal fun BufferedSource.readPicture(): ByteArray {
    if (request(MOST_BYTES + 1)) throw IOException("Too large")
    return readByteArray()
}

/** For pictures of no source, asked for as [coverAt] does: what loads there loads again. */
internal fun Call.Factory.asCoverAt() = Call.Factory {
    newCall(it.newBuilder().headers(it.headers.newBuilder().addAll(refererOf(it.url)).build()).build())
}

/** Many sites give their pictures only to pages of their own. */
private fun refererOf(link: HttpUrl) = Headers.headersOf("Referer", "${link.scheme}://${link.host}/")

/** More than any cover has. */
private const val MOST_BYTES = 32L * 1024 * 1024
