@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.conversation

import android.net.Uri
import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import sh.hnet.messages.R
import sh.hnet.messages.mms.OutgoingFiles
import sh.hnet.messages.model.Attachment
import sh.hnet.messages.model.OutgoingAttachment
import sh.hnet.messages.model.Playback
import sh.hnet.messages.ui.viewer.SpeedChip

/** Digits of one width: a running time doesn't shake. */
private val TabularDigits = "tnum"

private fun TextStyle.tabular() = copy(fontFeatureSettings = TabularDigits)

/**
 * A voice note's controls (SPEC §4.6, with the family's player: Music's and the viewer's seek slider instead of SPEC's wavy line – owner, 1 Dec 2026): play/pause, 40 dp, round at rest and a rounded square while playing (M3 Expressive's toggle shapes), the seek slider with a 16 dp track, the time "0:12 / 0:41"; in a bubble also the speed chip of the viewer (the family's menu of speeds). One note plays at a time ([VoicePlayer]).
 *
 * @param key The note for the player
 * @param lengthMs Its length; null while unknown
 * @param inBubble Two rows with the speed chip (a bubble); one row with the time after the slider (the composer's preview)
 */
@Composable
fun VoiceControls(key: String, uri: Uri, lengthMs: Long?, inBubble: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, sent: Boolean = false) {
    val player = LocalVoicePlayer.current ?: return
    val playing = player.key == key && player.playing
    // Nothing plays while a note is recorded: the microphone would take it in
    @Suppress("NAME_SHADOWING") val enabled = enabled && !player.locked
    var position by remember(key) { mutableLongStateOf(player.position(key)) }
    LaunchedEffect(key, player.key, playing) {
        while (true) {
            position = player.position(key)
            if (!playing) break
            delay(100)
        }
    }
    val length = lengthMs ?: 0L
    // Colors for what the controls sit on (owner's screenshot, 1 Dec 2026: M3's defaults for a surface vanished in a sent bubble): on a sent message's primaryContainer the bubble's own content color, the play button inverted (onPrimaryContainer with the container's color in it) and inversePrimary for the rest of the track – one tone from the container's in either theme; on a received bubble or the composer's pill the filled button in primary and M3's slider
    val scheme = MaterialTheme.colorScheme
    val toggleColors = if (sent) {
        IconButtonDefaults.filledIconToggleButtonColors(containerColor = scheme.onPrimaryContainer, contentColor = scheme.primaryContainer, checkedContainerColor = scheme.onPrimaryContainer, checkedContentColor = scheme.primaryContainer)
    } else {
        IconButtonDefaults.filledIconToggleButtonColors(containerColor = scheme.primary, contentColor = scheme.onPrimary, checkedContainerColor = scheme.primary, checkedContentColor = scheme.onPrimary)
    }
    val sliderColors = if (sent) SliderDefaults.colors(thumbColor = scheme.onPrimaryContainer, activeTrackColor = scheme.onPrimaryContainer, inactiveTrackColor = scheme.inversePrimary) else SliderDefaults.colors()
    val sliderState = remember(key) { SliderState() }
    var dragging by remember(key) { mutableStateOf(false) }
    if (!dragging && length > 0) sliderState.value = (position.toFloat() / length).coerceIn(0f, 1f)
    val shown = if (dragging) (sliderState.value * length).toLong() else position
    val time = stringResource(R.string.label_voice_time, Playback.timeText(shown), if (lengthMs == null) "–" else Playback.timeText(length))
    val toggle = @Composable {
        val label = stringResource(if (playing) R.string.content_description_pause else R.string.content_description_play)
        FilledIconToggleButton(
            checked = playing,
            onCheckedChange = { player.toggle(key, uri) },
            enabled = enabled,
            shapes = IconButtonDefaults.toggleableShapes(),
            colors = toggleColors,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(painterResource(if (playing) R.drawable.ic_pause_filled else R.drawable.ic_play_arrow_filled), contentDescription = label)
        }
    }
    val slider = @Composable { sliderModifier: Modifier ->
        Slider(
            state = sliderState,
            onValueChange = {
                dragging = true
                sliderState.value = it
            },
            onValueChangeFinished = {
                if (length > 0) player.seekTo(key, uri, (sliderState.value * length).toLong())
                position = (sliderState.value * length).toLong()
                dragging = false
            },
            enabled = enabled && length > 0,
            colors = sliderColors,
            thumb = { SliderDefaults.Thumb(interactionSource = remember { MutableInteractionSource() }, colors = sliderColors, enabled = enabled && length > 0) },
            track = { SliderDefaults.Track(sliderState = it, modifier = Modifier.height(16.dp), colors = sliderColors, enabled = enabled && length > 0, drawStopIndicator = null) },
            modifier = sliderModifier.semantics { stateDescription = time },
        )
    }
    if (inBubble) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            toggle()
            Column(Modifier.weight(1f)) {
                slider(Modifier)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(time, style = MaterialTheme.typography.labelMedium.tabular(), modifier = Modifier.weight(1f))
                    if (sent) SpeedChip(player.speed, onColor = scheme.onPrimaryContainer, outline = scheme.inversePrimary) { player.changeSpeed(it) } else SpeedChip(player.speed) { player.changeSpeed(it) }
                }
            }
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            toggle()
            slider(Modifier.weight(1f))
            Text(time, style = MaterialTheme.typography.labelMedium.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Audio a bubble plays itself: voice notes' formats (AMR, 3GPP, MP4/AAC, MP3, WAV, Ogg/Opus, FLAC); anything else (MIDI, iMelody, WMA) stays a file row opened in another app (review). */
private val PLAYABLE = setOf(
    "audio/amr", "audio/amr-wb", "audio/3gpp", "audio/3gpp2", "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/aac", "audio/aac-adts",
    "audio/mpeg", "audio/mp3", "audio/wav", "audio/x-wav", "audio/wave", "audio/ogg", "audio/opus", "audio/flac",
)

/** Whether a bubble plays [attachment] itself ([VoiceNote]). */
fun playableVoice(attachment: Attachment): Boolean = attachment.contentType.lowercase().substringBefore(';').trim() in PLAYABLE

/**
 * A voice note in a bubble (SPEC §4.6), sent or received: its part played from the provider, its length read once. Not while messages are being selected: the bubble takes the taps then; a long press anywhere on it selects the message, as on the other media (review). One the player can't play becomes a file row, opened in another app.
 */
@Composable
fun VoiceNote(note: Attachment, actions: MmsBubbleActions, sent: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val key = "part:${note.id}"
    if (LocalVoicePlayer.current?.failed?.contains(key) == true) {
        FileRow(note, actions)
        return
    }
    val uri = remember(note.id) { Attachments.partUri(note.id) }
    val length by produceState(VoiceLengths.peek(key), key) { value = VoiceLengths.of(context, key, uri) }
    val longPress by rememberUpdatedState(actions.longPress)
    VoiceControls(key, uri, length, inBubble = true, modifier = modifier.longPressFirst { longPress() }, enabled = !actions.selecting, sent = sent)
}

/**
 * A long press over controls that take every touch (the toggle, the slider): watched before them, it calls [onLongPress] when the finger stays put for the long-press time, and then takes the rest of the gesture; a tap or a drag goes on to them untouched.
 */
private fun Modifier.longPressFirst(onLongPress: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
            }
            true
        }
        if (ended == null) {
            onLongPress()
            // The rest of the gesture is the long press's: the controls under it don't get its lift as a tap
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

/**
 * The composer while a voice note is recorded (SPEC §4.5, board 07): in the field's place, a pill with a dot in the error color (owner: recording's red) breathing once a second, the time so far, a wavy line up to the limit and the limit itself. At the limit the recorder stops by itself.
 */
@Composable
fun RecordingPill(startedAt: Long, limitMs: Long, modifier: Modifier = Modifier) {
    var elapsed by remember(startedAt) { mutableLongStateOf(0L) }
    LaunchedEffect(startedAt) {
        while (true) {
            elapsed = SystemClock.elapsedRealtime() - startedAt
            delay(100)
        }
    }
    val breathing = rememberInfiniteTransition(label = "recording")
    val dot by breathing.animateFloat(0.25f, 1f, infiniteRepeatable(tween(500, easing = LinearEasing), RepeatMode.Reverse), label = "dot")
    val colors = MaterialTheme.colorScheme
    val said = stringResource(R.string.label_recording, Playback.timeText(elapsed))
    Row(
        modifier.height(48.dp).background(colors.surfaceContainerHigh, RoundedCornerShape(24.dp)).padding(horizontal = 16.dp).semantics { stateDescription = said },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // The error color, as recording is shown everywhere (owner, 1 Dec 2026; SPEC: primary)
        Box(Modifier.size(10.dp).alpha(dot).background(colors.error, CircleShape))
        Text(Playback.timeText(elapsed), style = MaterialTheme.typography.labelLarge.tabular())
        LinearWavyProgressIndicator(progress = { (elapsed.toFloat() / limitMs.coerceAtLeast(1)).coerceIn(0f, 1f) }, modifier = Modifier.weight(1f))
        Text(Playback.timeText(limitMs), style = MaterialTheme.typography.labelMedium.tabular(), color = colors.onSurfaceVariant)
    }
}

/** The composer's preview of a recorded note (board 07): in the field's place, a pill with the note's controls; the note is the message's one attachment, kept in the draft as the others. */
@Composable
fun VoicePreviewPill(note: OutgoingAttachment, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val key = "draft:${note.id}"
    val uri = remember(note.id) { Uri.fromFile(OutgoingFiles.file(context, note)) }
    val player = LocalVoicePlayer.current
    // Deleted or sent: the player lets it go
    DisposableEffect(key) { onDispose { player?.forget(key) } }
    Box(modifier.height(48.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(24.dp)).padding(start = 4.dp, end = 16.dp), contentAlignment = Alignment.CenterStart) {
        VoiceControls(key, uri, note.durationMs.takeIf { it > 0 }, inBubble = false)
    }
}
