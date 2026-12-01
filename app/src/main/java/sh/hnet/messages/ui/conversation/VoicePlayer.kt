package sh.hnet.messages.ui.conversation

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The conversation's voice notes player (SPEC §4.6): one ExoPlayer for the screen, so one note plays at a time – starting another stops the one playing. It takes the audio focus as speech: a call or another app's sound pauses it (Media3 pauses speech rather than ducking under it), and unplugged headphones pause it. Keyed by the note ([key]: a part's id, or the composer's preview).
 */
@OptIn(UnstableApi::class)
class VoicePlayer(context: Context) {
    private val app = context.applicationContext

    /** The note loaded, or null. */
    var key by mutableStateOf<String?>(null)
        private set

    /** Playing as wanted (a moment's buffering isn't a pause). */
    var playing by mutableStateOf(false)
        private set

    var speed by mutableFloatStateOf(1f)
        private set

    /** Notes the player couldn't play (a format it has no decoder for, a damaged file): their bubbles offer them to other apps instead (review). */
    val failed = mutableStateSetOf<String>()

    /** While a note is recorded nothing plays: the microphone would take it in (review). */
    private val lockedState = mutableStateOf(false)
    var locked: Boolean
        get() = lockedState.value
        set(value) {
            lockedState.value = value
            if (value) created?.pause()
        }

    private var created: ExoPlayer? = null

    /** Made with the first note played: a conversation without notes never builds one (review). */
    private val player: ExoPlayer
        get() = created ?: ExoPlayer.Builder(app)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                addListener(object : Player.Listener {
                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        playing = playWhenReady && playbackState != Player.STATE_ENDED
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        // At its end the note stops and goes back to its start, ready to play again
                        if (playbackState == Player.STATE_ENDED) {
                            playWhenReady = false
                            seekTo(0)
                        }
                        playing = playWhenReady && playbackState != Player.STATE_ENDED
                    }

                    // Can't be played: unloaded, and its bubble offers it to other apps
                    override fun onPlayerError(error: PlaybackException) {
                        key?.let(failed::add)
                        stop()
                        clearMediaItems()
                        key = null
                        playing = false
                    }
                })
                created = this
            }

    /** Where [key] is, in milliseconds: the player's position while it is loaded, else 0. */
    fun position(key: String): Long = if (this.key == key) created?.currentPosition?.coerceAtLeast(0) ?: 0 else 0

    /** Plays or pauses [key] ([uri] its sound); another note loaded stops. Nothing while recording. */
    fun toggle(key: String, uri: Uri) {
        if (locked) return
        if (this.key == key) {
            player.playWhenReady = !player.playWhenReady
            return
        }
        load(key, uri)
        player.play()
    }

    /** Moves [key] to [ms]; loaded first, paused, when another note is (review: it played on). */
    fun seekTo(key: String, uri: Uri, ms: Long) {
        if (this.key != key) {
            player.playWhenReady = false
            load(key, uri)
        }
        player.seekTo(ms.coerceAtLeast(0))
    }

    /** For every note played after, until the screen goes; the pitch stays. */
    fun changeSpeed(value: Float) {
        speed = value
        created?.setPlaybackParameters(PlaybackParameters(value))
    }

    fun pause() {
        created?.pause()
    }

    /** [key] is gone (a preview deleted or sent): unloaded when it is the one loaded. */
    fun forget(key: String) {
        if (this.key != key) return
        created?.stop()
        created?.clearMediaItems()
        this.key = null
        playing = false
    }

    fun release() {
        created?.release()
        created = null
    }

    private fun load(key: String, uri: Uri) {
        val loading = player
        loading.setMediaItem(MediaItem.fromUri(uri))
        loading.setPlaybackParameters(PlaybackParameters(speed))
        loading.prepare()
        this.key = key
    }
}

/** The screen's voice notes player, for the bubbles and the composer's preview. */
val LocalVoicePlayer = staticCompositionLocalOf<VoicePlayer?> { null }

/** Voice notes' lengths, read once from their files (the player knows a note's only once loaded). */
object VoiceLengths {
    private val known = LruCache<String, Long>(64)

    fun peek(key: String): Long? = known.get(key)

    /** [uri]'s length in milliseconds, or null when it can't be read. */
    suspend fun of(context: Context, key: String, uri: Uri): Long? {
        known.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                MediaMetadataRetriever().use { retriever ->
                    retriever.setDataSource(context, uri)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                }
            } catch (_: Exception) {
                null
            }?.also { known.put(key, it) }
        }
    }
}
