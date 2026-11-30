package sh.hnet.messages.ui.viewer

import android.content.Context
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import sh.hnet.messages.model.Playback

/**
 * The viewer's video player (Gallery's, SPEC §5.7): one ExoPlayer for one opening of the viewer, handed to whichever video page settles. Muted by default; with sound it takes the audio focus (and pauses when another app takes it), muted it takes none, so other apps' music goes on.
 */
@OptIn(UnstableApi::class)
class ViewerPlayer(context: Context) {
    /**
     * What the controls show for the video loaded. The position isn't here: the card reads it while shown.
     *
     * @param part The video's MMS part
     * @param ended Stopped on its last frame (videos over 10 s)
     * @param error The video can't be played (no decoder for it, a damaged file): the page shows the problem card
     */
    data class State(
        val part: Long? = null,
        val playing: Boolean = false,
        val durationMs: Long? = null,
        val frameRate: Float? = null,
        val hasAudio: Boolean? = null,
        val ended: Boolean = false,
        val speed: Float = 1f,
        val muted: Boolean = true,
        val error: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext)
        .build()
        .apply {
            volume = 0f
            playWhenReady = false
            addListener(object : Player.Listener {
                // Playing as wanted, not as running: a video buffering for a moment isn't "paused" (Gallery: Pause read it so and played it again)
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    _state.value = _state.value.copy(playing = wanted())
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState != Player.STATE_ENDED) _state.value = _state.value.copy(playing = wanted())
                    if (playbackState == Player.STATE_READY) {
                        val length = duration.takeIf { it != C.TIME_UNSET && it > 0 }
                        // Short videos loop; longer ones stop on their last frame
                        repeatMode = if (length != null && Playback.loops(length)) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                        _state.value = _state.value.copy(durationMs = length, ended = false)
                    }
                    if (playbackState == Player.STATE_ENDED) _state.value = _state.value.copy(ended = true, playing = false)
                }

                override fun onPlayerError(error: PlaybackException) {
                    _state.value = _state.value.copy(error = true, playing = false)
                }

                override fun onTracksChanged(tracks: Tracks) {
                    val video = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }?.getTrackFormat(0)
                    _state.value = _state.value.copy(
                        frameRate = video?.frameRate?.takeIf { it > 0 },
                        hasAudio = tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO },
                    )
                }
            })
        }

    // Not after an error: the player goes idle still wanting to play, and the viewer would hide its chrome over the problem card
    private fun wanted(): Boolean = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playerError == null

    // Where each video was left in this opening, to go on from there (as Gallery)
    private val positions = HashMap<Long, Long>()

    /** The video now on screen: loaded and played from where it was left in this opening (from the start the first time). */
    fun show(part: Long) {
        val current = _state.value.part
        if (current == part) {
            player.play()
            return
        }
        if (current != null) positions[current] = player.currentPosition
        player.setPlaybackParameters(PlaybackParameters(1f))
        player.setSeekParameters(SeekParameters.DEFAULT)
        player.setMediaItem(MediaItem.fromUri("content://mms/part/$part".toUri()), positions[part] ?: 0L)
        player.prepare()
        player.play()
        _state.value = State(part = part, muted = _state.value.muted)
    }

    /** The page was swiped away: the video pauses where it is. */
    fun pauseFor(part: Long) {
        if (_state.value.part == part) player.pause()
    }

    fun positionMs(): Long = player.currentPosition

    fun togglePlay() {
        if (_state.value.ended) {
            player.seekTo(0)
            player.play()
        } else if (player.playWhenReady) player.pause() else player.play()
    }

    /** One frame back or forward, paused only. */
    fun step(forward: Boolean) {
        if (wanted()) return
        player.setSeekParameters(SeekParameters.EXACT)
        val frame = Playback.frameMs(_state.value.frameRate)
        val target = (player.currentPosition + if (forward) frame else -frame).coerceIn(0L, _state.value.durationMs ?: Long.MAX_VALUE)
        player.seekTo(target)
        _state.value = _state.value.copy(ended = false)
    }

    /** Scrubbing: the nearest key frame while the finger moves, the exact frame when it lifts. */
    fun scrubTo(ms: Long) {
        player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
        player.seekTo(ms)
    }

    fun endScrub(ms: Long) {
        player.setSeekParameters(SeekParameters.EXACT)
        player.seekTo(ms)
        _state.value = _state.value.copy(ended = false)
    }

    /** For this video only; the pitch stays. */
    fun setSpeed(speed: Float) {
        player.setPlaybackParameters(PlaybackParameters(speed))
        _state.value = _state.value.copy(speed = speed)
    }

    /** Sound for this opening of the viewer. With sound the player handles the audio focus, pausing when another app takes it; muted it takes none. */
    fun setMuted(muted: Boolean) {
        val attributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
        player.setAudioAttributes(attributes, !muted)
        player.volume = if (muted) 0f else 1f
        _state.value = _state.value.copy(muted = muted)
    }

    fun release() = player.release()
}
