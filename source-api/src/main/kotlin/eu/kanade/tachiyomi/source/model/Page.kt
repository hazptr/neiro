package eu.kanade.tachiyomi.source.model

import android.net.Uri
import eu.kanade.tachiyomi.network.ProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonNames

@Serializable
open class Page(
    val index: Int,
    val url: String = "",
    var imageUrl: String? = null,
    @Transient var uri: Uri? = null, // Deprecated but can't be deleted due to extensions
) : ProgressListener {

    /**
     * A page as tachiyomix declares it. The app numbers pages itself, so [index] is 0 until it does.
     *
     * @since tachiyomix 1.7
     */
    constructor(url: String = "", imageUrl: String? = null, musicKey: String? = null) : this(0, url, imageUrl) {
        this.musicKey = musicKey
    }

    constructor() : this(0)

    val number: Int
        get() = index + 1

    /**
     * Key of the music playing while this page is shown, turned into a request with
     * [musicRequest][eu.kanade.tachiyomi.source.online.HttpSource.musicRequest] right before it's played or
     * downloaded. Consecutive pages with the same key are one track; a different key starts a new one. `null` for
     * no music.
     *
     * @since tachiyomix 1.7
     */
    @OptIn(ExperimentalSerializationApi::class)
    @JsonNames("backgroundMusicUrl")
    var musicKey: String? = null

    /**
     * Copies source-provided data that the constructor the app rebuilds pages with does not carry.
     *
     * Every place that rebuilds a page has to call this or the data is silently dropped, which
     * has already happened once for each property added here. Keep the copying in one place so
     * the next property only has to be handled once.
     */
    fun copySourceDataInto(target: Page) {
        target.musicKey = musicKey
    }

    @Transient
    private val _statusFlow = MutableStateFlow<State>(State.Queue)

    @Transient
    val statusFlow = _statusFlow.asStateFlow()
    var status: State
        get() = _statusFlow.value
        set(value) {
            _statusFlow.value = value
        }

    @Transient
    private val _progressFlow = MutableStateFlow(0)

    @Transient
    val progressFlow = _progressFlow.asStateFlow()
    var progress: Int
        get() = _progressFlow.value
        set(value) {
            _progressFlow.value = value
        }

    override fun update(bytesRead: Long, contentLength: Long, done: Boolean) {
        progress = if (contentLength > 0) {
            (100 * bytesRead / contentLength).toInt()
        } else {
            -1
        }
    }

    sealed interface State {
        data object Queue : State
        data object LoadPage : State
        data object DownloadImage : State
        data object Ready : State
        data class Error(val error: Throwable) : State
    }
}
