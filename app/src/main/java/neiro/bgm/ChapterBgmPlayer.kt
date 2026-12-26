package neiro.bgm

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
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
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
 * decisions - settle debounce, supersede, enable/disable, mute - live in [BgmCueMachine];
 * this class only carries out what it decides.
 *
 * Each track gets its own player, so a swap crossfades: the outgoing player is detached from
 * [player] before its fade-out starts. Online tracks stream through [BgmCache], so a replay of one
 * stored whole costs no network.
 */
@OptIn(UnstableApi::class)
class ChapterBgmPlayer(
    private val scope: CoroutineScope,
    private val context: Context,
    private val bgmCache: BgmCache,
    /**
     * Music may not go on by itself: audio focus was refused or went to another app for good, or the headphones are
     * out. The caller turns the mute on, so unmuting plays on from there.
     */
    private val onSilenced: () -> Unit,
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
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        player?.pause()
                        onSilenced()
                    }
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

    fun onPageChanged(
        track: BgmTrack?,
        source: HttpSource?,
        enabled: Boolean,
        muted: Boolean,
        chapterEnd: Boolean,
    ) = cueMachine.onPageChanged(track, source, enabled, muted, chapterEnd)

    /**
     * Downloaded tracks stream from storage: plain files and document uris directly, archive
     * entries through [ArchiveTrackDataSource]. Everything else streams through [BgmCache], so
     * playback starts once enough is buffered and the cache fills as it plays; a track
     * that has been stored whole needs no network.
     */
    override suspend fun load(track: BgmTrack, source: HttpSource?): MediaSource? {
        if (bgmCache.recentlyFailed(track.id)) return null
        val local = track.localUri?.let(Uri::parse)
        val mediaItem = MediaItem.Builder().setUri(local ?: bgmCache.streamUri(track))
        val dataSourceFactory = when {
            local != null && isArchiveTrackUri(local) -> ArchiveTrackDataSource.Factory(context)
            local != null -> DefaultDataSource.Factory(context)
            source == null -> return null
            else -> {
                mediaItem.setCustomCacheKey(bgmCache.keyOf(track.id))
                bgmCache.dataSourceFactory(track, source)
            }
        }
        return ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem.build())
    }

    override suspend fun start(item: MediaSource, id: String): Boolean =
        withContext(Dispatchers.Main) {
            // Muted between the cue machine's check and here
            if (muted) return@withContext false
            // In the background it is only prepared: resume() asks for focus
            if (!pausedByLifecycle && !requestFocus()) {
                logcat(LogPriority.WARN) { "[BGM] audio focus denied for $id" }
                // Not left as "unmuted but silent": the reader is shown the mute, and unmuting retries
                scope.launch(Dispatchers.Main) { onSilenced() }
                return@withContext false
            }
            val exo = ExoPlayer.Builder(context)
                .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ false)
                .setHandleAudioBecomingNoisy(true)
                .build()
            exo.volume = 0f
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
                // A track plays once. One that has run out otherwise holds a player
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
            // Headphones unplugged: ExoPlayer has paused, and music should not resume on its own. Also when only a track
            // fading out noticed, with the next one still loading.
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) onSilenced()
        }

        override fun onPlayerError(error: PlaybackException) {
            logcat(LogPriority.WARN, error) { "[BGM] playback error ${error.errorCodeName} for $id" }
            // A track that can't be fetched or read waits out the backoff instead of being retried on
            // every page turn of its cue. A decoder taken by another app or output trouble says nothing about the track.
            val isTrackAtFault = error.errorCode in
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED until
                PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
            if (isTrackAtFault) bgmCache.markFailed(id)
            scope.launch(Dispatchers.IO) { bgmCache.dropUnplayable(id, error.errorCode) }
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
                        onSilenced()
                        return@launch
                    }
                    exo.play()
                }
                fade(exo, from = exo.volume, to = 1f, millis = FADE_IN_MS)
            }
        }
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

    /** The reader is left: other apps get their volume back. */
    fun pause() {
        pausedByLifecycle = true
        val exo = player ?: return
        exo.pause()
        abandonFocus()
    }

    fun resume() {
        if (!pausedByLifecycle) return
        pausedByLifecycle = false
        val exo = player ?: return
        if (muted) return
        if (requestFocus()) exo.play() else onSilenced()
    }

    /** Immediate teardown, for a playback error and reader exit. No fade: the scope may be dying. */
    fun stop() {
        cueMachine.reset()
        muteJob?.cancel()
        player?.release()
        player = null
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
