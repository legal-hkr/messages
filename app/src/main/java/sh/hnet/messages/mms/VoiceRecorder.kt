package sh.hnet.messages.mms

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import sh.hnet.messages.R
import sh.hnet.messages.model.AttachmentKind
import sh.hnet.messages.model.MmsLimits
import sh.hnet.messages.model.OutgoingAttachment
import sh.hnet.messages.model.VoiceNotes
import sh.hnet.messages.model.VoiceQuality

/**
 * A voice note being recorded (SPEC §4.5, LOGIKA §8): the microphone only between [start] and [stop] or [cancel] (Android shows its green dot meanwhile), into a new file in the conversation's folder of attachments, in [VoiceQuality]'s format, up to what one MMS of the carrier's takes – at that limit the recorder stops by itself and says so through [start]'s `onLimit`. One recording at a time; on the main thread.
 */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var quality = VoiceQuality.QUALITY
    private var startedAt = 0L

    val recording: Boolean get() = recorder != null

    /**
     * Starts recording for the conversation [threadId]. False when the microphone can't be had (taken by a call, no permission, no microphone).
     *
     * @param onLimit The recording reached its length or size limit and stopped taking sound: [stop] it
     */
    fun start(threadId: Long, quality: VoiceQuality, limits: MmsLimits, onLimit: () -> Unit): Boolean {
        if (recorder != null) return false
        val dir = OutgoingFiles.dir(context, threadId).apply { mkdirs() }
        val target = File(dir, UUID.randomUUID().toString())
        val started = MediaRecorder(context)
        return try {
            started.setAudioSource(MediaRecorder.AudioSource.MIC)
            if (quality == VoiceQuality.QUALITY) {
                started.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                started.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            } else {
                started.setOutputFormat(MediaRecorder.OutputFormat.THREE_GPP)
                started.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB)
            }
            started.setAudioChannels(1)
            started.setAudioSamplingRate(quality.sampleRate)
            started.setAudioEncodingBitRate(quality.bitrate)
            started.setMaxDuration(VoiceNotes.limitMs(limits.budget, quality).toInt())
            started.setMaxFileSize(limits.budget)
            started.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED || what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) onLimit()
            }
            started.setOutputFile(target)
            started.prepare()
            started.start()
            recorder = started
            file = target
            this.quality = quality
            startedAt = SystemClock.elapsedRealtime()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't start recording: ${e.javaClass.simpleName}")
            started.release()
            target.delete()
            false
        }
    }

    /** Stops: the note as an attachment of [threadId]'s (its file kept), or null when nothing usable was recorded (too short, the encoder had no data) – the file then goes. */
    fun stop(threadId: Long, limits: MmsLimits): OutgoingAttachment? {
        val stopping = recorder ?: return null
        val target = file
        recorder = null
        file = null
        val ok = try {
            stopping.stop()
            true
        } catch (e: RuntimeException) {
            // Stopped before any sound was encoded
            Log.w(TAG, "A recording stopped without sound: ${e.javaClass.simpleName}")
            false
        } finally {
            stopping.release()
        }
        if (target == null) return null
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        // A stop that failed may still have left a whole note (review): kept when the file says how long it is
        val length = if (ok) lengthOf(target) ?: elapsed else if (target.length() > 0) lengthOf(target) ?: 0L else 0L
        if (length < VoiceNotes.SHORTEST_MS || target.length() == 0L) {
            target.delete()
            return null
        }
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val name = "${context.getString(R.string.label_voice_note)}_$stamp.${quality.extension}"
        return OutgoingAttachment(
            target.name, AttachmentKind.AUDIO, quality.contentType, name, target.length(),
            tooLarge = target.length() > limits.budget, file = "$threadId/${target.name}", durationMs = length, voice = true,
        )
    }

    /** Stops and throws the recording away. */
    fun cancel() {
        val stopping = recorder ?: return
        recorder = null
        runCatching { stopping.stop() }
        stopping.release()
        file?.delete()
        file = null
    }

    private fun lengthOf(file: File): Long? = try {
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(file.path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        }
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val TAG = "VoiceRecorder"
    }
}
