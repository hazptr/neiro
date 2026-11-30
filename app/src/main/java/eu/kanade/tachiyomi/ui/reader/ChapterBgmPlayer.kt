package eu.kanade.tachiyomi.ui.reader

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.content.getSystemService
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import eu.kanade.tachiyomi.data.cache.BgmCache
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import neiro.bgm.BgmTrack
import tachiyomi.core.common.util.system.logcat

private const val FADE_IN_MS = 900L
private const val FADE_OUT_MS = 600L
private const val FADE_STEPS = 24

/**
 * A track still fading out when the mute comes finishes in this long instead: the mute is meant to
 * stop the music, but a short ramp still avoids the click of cutting a playing track dead.
 */
private const val MUTED_FADE_OUT_MS = 150L

/**
 * ExoPlayer output for source-provided background music: audio focus and crossfades. Cue
 * decisions - settle debounce, supersede, enable/disable, loop changes - live in [BgmCueMachine];
 * this class only carries out what it decides.
 *
 * Each track gets its own player, so a swap crossfades: the outgoing player is detached from
 * [player] before its fade-out starts. Tracks play from [BgmCache], so a replay costs no network.
 */
@OptIn(UnstableApi::class)
class ChapterBgmPlayer(
    private val scope: CoroutineScope,
    private val context: Context,
    private val bgmCache: BgmCache,
    /** Audio focus was refused for a track the reader wants: the caller should show the mute as on. */
    private val onFocusDenied: () -> Unit = {},
) : BgmCueMachine.Output<MediaSource> {

    private val audioManager = context.getSystemService<AudioManager>()

    private val cueMachine = BgmCueMachine(scope, this)

    private var player: ExoPlayer? = null

    /** True from the moment a track is wanted until it is audible or has failed. */
    val loading get() = cueMachine.loading

    /** Intent to be paused, independent of whether a player currently exists or is playing. */
    private var pausedByLifecycle = false

    /** The session's mute: the current player is paused, and none is started until it is lifted. */
    private var muted = false
    private var muteJob: Job? = null

    /**
     * Requested by hand rather than through ExoPlayer, which takes full focus for music and so
     * pauses whatever else is playing. Background music should duck other audio, not stop it.
     */
    private val focusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> stop()
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> player?.pause()
                    AudioManager.AUDIOFOCUS_GAIN -> if (!pausedByLifecycle && !muted) player?.play()
                }
            }
            .build()
    }

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    fun onPageChanged(track: BgmTrack?, source: HttpSource?, enabled: Boolean, loop: Boolean, muted: Boolean) =
        cueMachine.onPageChanged(track, source, enabled, loop, muted)

    /**
     * Downloaded tracks are plain files or document uris and are read directly. Everything else
     * plays from the cache once it is fully stored there: tracks extracted from an archive already
     * are, and remote tracks are fetched through [BgmCache.prefetch] first. Streaming straight into
     * the cache instead made the player a second writer, and the page preloader, finding the entry
     * locked, then re-downloaded the whole track for every page it loaded.
     */
    override suspend fun load(track: BgmTrack, source: HttpSource?): MediaSource? {
        val scheme = Uri.parse(track.url).scheme
        val isLocal = scheme in setOf("file", "content")
        if (!isLocal && scheme != BgmCache.CACHED_SCHEME && !bgmCache.prefetch(track, source)) {
            logcat(LogPriority.WARN) { "[BGM] fetch failed for ${track.id}" }
            return null
        }
        val dataSourceFactory = if (isLocal) {
            DefaultDataSource.Factory(context)
        } else {
            bgmCache.dataSourceFactory(source)
        }
        val mediaItem = MediaItem.Builder()
            .setUri(track.url)
            // A track stored from an archive carries its cache key as the uri's authority
            .setCustomCacheKey(
                if (scheme ==
                    BgmCache.CACHED_SCHEME
                ) {
                    Uri.parse(track.url).authority
                } else {
                    bgmCache.keyOf(track.id)
                },
            )
            .build()
        return ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem)
    }

    override suspend fun start(item: MediaSource, id: String, loop: Boolean): Boolean =
        withContext(Dispatchers.Main) {
            // Muted between the cue machine's check and here
            if (muted) return@withContext false
            if (!requestFocus()) {
                logcat(LogPriority.WARN) { "[BGM] audio focus denied for $id" }
                // Not left as "unmuted but silent": the reader is shown the mute, and unmuting retries
                scope.launch(Dispatchers.Main) { onFocusDenied() }
                return@withContext false
            }
            val exo = ExoPlayer.Builder(context)
                .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ false)
                .setHandleAudioBecomingNoisy(true)
                .build()
            exo.volume = 0f
            exo.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            exo.addListener(TrackListener(exo, id))
            exo.setMediaSource(item)
            exo.playWhenReady = !pausedByLifecycle
            exo.prepare()
            player = exo
            true
        }

    private inner class TrackListener(private val exo: ExoPlayer, private val id: String) : Player.Listener {

        private var fadedIn = false

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (player !== exo) return
            when (playbackState) {
                Player.STATE_READY -> if (!fadedIn) {
                    fadedIn = true
                    cueMachine.onTrackSettled(id)
                    // Tracked with the mute's job so a mute (or unmute) during the fade-in replaces
                    // it instead of two ramps writing the volume at once. Muted: setMuted(false)
                    // fades in from the held volume.
                    if (!muted) {
                        muteJob?.cancel()
                        muteJob = scope.launch(Dispatchers.Main) {
                            fade(exo, from = exo.volume, to = 1f, millis = FADE_IN_MS)
                        }
                    }
                }
                // Only reached when not looping. A track that has run out otherwise holds a player
                // and audio focus for the rest of its cue, which can be most of a scene. Clearing
                // the active track also lets it play again if the reader leaves the cue and comes
                // back; staying put does not restart it.
                Player.STATE_ENDED -> {
                    player = null
                    muteJob?.cancel()
                    cueMachine.onPlaybackEnded(id)
                    exo.release()
                    abandonFocus()
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Headphones unplugged: ExoPlayer has paused, and music should not resume on its own
            if (player === exo && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) stop()
        }

        override fun onPlayerError(error: PlaybackException) {
            logcat(LogPriority.WARN) { "[BGM] playback error ${error.errorCodeName} for $id" }
            if (player === exo) stop()
        }
    }

    /**
     * Mute pauses rather than releases: the track fades out, then pauses where it is and gives up
     * audio focus, and unmuting plays on from there. Nothing can start while muted, see [start].
     */
    override fun setMuted(muted: Boolean) {
        if (this.muted == muted) return
        this.muted = muted
        muteJob?.cancel()
        // Players still fading out from a cue change need no call here: their fade loop reads
        // [muted] and finishes at MUTED_FADE_OUT_MS speed.
        val exo = player ?: return
        muteJob = scope.launch(Dispatchers.Main) {
            if (muted) {
                fade(exo, from = exo.volume, to = 0f, millis = FADE_OUT_MS)
                exo.pause()
                abandonFocus()
            } else {
                if (!pausedByLifecycle) {
                    if (!requestFocus()) {
                        // Stay paused and muted, and tell the UI, rather than sit silent while it shows
                        // music on. Unmuting again asks for focus again.
                        logcat(LogPriority.WARN) { "[BGM] audio focus denied on unmute" }
                        this@ChapterBgmPlayer.muted = true
                        onFocusDenied()
                        return@launch
                    }
                    exo.play()
                }
                fade(exo, from = exo.volume, to = 1f, millis = FADE_IN_MS)
            }
        }
    }

    override fun setLooping(loop: Boolean) {
        player?.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    /**
     * Fades the current track out and releases it. Detaches [player] first so a track starting
     * during the fade crossfades with it instead of the two fighting over one reference.
     */
    override fun fadeOutAndRelease() {
        val exo = player ?: return
        player = null
        muteJob?.cancel()
        scope.launch(Dispatchers.Main) {
            try {
                // A paused or silent player (held through a mute) has nothing to fade
                if (exo.playWhenReady && exo.volume > 0f) fadeOutgoing(exo)
            } finally {
                exo.release()
                // Only give up focus if nothing else claimed it while fading out.
                if (player == null) abandonFocus()
            }
        }
    }

    /** Linear fade to silence that finishes sooner once muted, even if the mute comes mid-fade. */
    private suspend fun fadeOutgoing(exo: ExoPlayer) {
        val step = exo.volume / FADE_STEPS
        var volume = exo.volume
        while (volume > 0f) {
            val speed = if (muted) FADE_OUT_MS / MUTED_FADE_OUT_MS else 1L
            volume = (volume - step * speed).coerceAtLeast(0f)
            exo.volume = volume
            delay(FADE_OUT_MS / FADE_STEPS)
        }
    }

    /**
     * Ramps [exo] between two volumes. Cancelling the caller simply abandons the ramp, which is why
     * a fade holds its own player reference rather than reading [player]. Setting the volume only
     * posts to the playback thread, so stepping on the main thread costs nothing mid-scroll.
     */
    private suspend fun fade(exo: ExoPlayer, from: Float, to: Float, millis: Long) {
        val stepDelay = millis / FADE_STEPS
        for (i in 1..FADE_STEPS) {
            // A fade-in yields to the fade-out of a player that has since been superseded
            if (to > from && (player !== exo || muted)) return
            exo.volume = from + (to - from) * (i / FADE_STEPS.toFloat())
            delay(stepDelay)
        }
    }

    fun pause() {
        pausedByLifecycle = true
        player?.pause()
    }

    fun resume() {
        if (!pausedByLifecycle) return
        pausedByLifecycle = false
        if (!muted && requestFocus()) player?.play()
    }

    /** Immediate teardown, for audio-focus loss and reader exit. No fade: the scope may be dying. */
    fun stop() {
        cueMachine.reset()
        muteJob?.cancel()
        player?.release()
        player = null
        pausedByLifecycle = false
        abandonFocus()
    }

    private fun requestFocus(): Boolean {
        val manager = audioManager ?: return true
        return manager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        audioManager?.abandonAudioFocusRequest(focusRequest)
    }
}
