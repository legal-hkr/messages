@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.conversation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import sh.hnet.messages.R
import sh.hnet.messages.model.Counter
import sh.hnet.messages.model.Sim
import sh.hnet.messages.phone.PhoneProblem

/**
 * The composer (SPEC §4.2, §5.4), as SMS needs it: 12 dp from the sides and the bottom, as the bubbles and as Dialer's RTT field (owner, 29 Nov 2026; SPEC: 8 dp): one row, the field in a 24 dp pill on `surfaceContainerHigh`, growing to six lines, 8 dp, and Send with the part counter drawn around it ([PartRing], SPEC-part-counter). Nothing above the row: the SIM is in the top bar (SPEC-sim-and-composer). Attachments, the voice note and the "MMS" mark come with their stages.
 */
@Composable
fun Composer(
    field: TextFieldState,
    state: ComposerState,
    sim: SimState,
    onSend: () -> Unit,
    onChooseSim: (Sim) -> Unit,
    onDismissSimAsk: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // The 8 dp between the field and Send is always there: the ring is drawn in it, so nothing moves when it shows
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val placeholder = stringResource(R.string.hint_text_message)
            BasicTextField(
                state = field,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                cursorBrush = SolidColor(colors.primary),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .background(colors.surfaceContainerHigh, RoundedCornerShape(24.dp))
                    .semantics { contentDescription = placeholder },
                decorator = { inner ->
                    // 12 dp above and below a 24 sp line: 48 dp, as Send
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        if (field.text.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, maxLines = 1)
                        inner()
                    }
                },
            )
            val send = stringResource(R.string.content_description_send)
            val parts = state.counter?.parts ?: 1
            val partsSaid = if (parts > 1) pluralStringResource(R.plurals.content_description_parts, parts, parts) else ""
            // With the ring, Send's container shrinks inside its 48 dp to make room (owner, 29 Nov 2026); the icon and the touch target keep their size
            val shrink by animateFloatAsState(if (state.counter != null) 1f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "sendShrink")
            val inset = with(LocalDensity.current) { (RING_ROOM * shrink).toPx() }
            val shape = remember(inset) { GenericShape { size, _ -> addOval(Rect(inset, inset, size.width - inset, size.height - inset)) } }
            // Nothing above the row (SPEC-sim-and-composer §8): the SIM is in the top bar; Send asks for one only when nothing tells (§5)
            Box {
                PartRing(state.counter) {
                    // No SIM to send with: Send off, and why (SPEC §5.18)
                    val blocked = if (sim.blocked) stringResource(if (sim.problem == PhoneProblem.SIM_LOCKED) R.string.title_sim_locked else R.string.title_no_sim) else ""
                    FilledIconButton(
                        onClick = onSend,
                        enabled = state.canSend && !sim.blocked,
                        shape = shape,
                        modifier = Modifier.size(48.dp).semantics {
                            contentDescription = send
                            when {
                                blocked.isNotEmpty() -> stateDescription = blocked
                                partsSaid.isNotEmpty() -> stateDescription = partsSaid
                            }
                        },
                    ) {
                        Icon(painterResource(R.drawable.ic_send), contentDescription = null)
                    }
                }
                SendWithMenu(expanded = sim.asking, sim = sim, onChoose = onChooseSim, onDismiss = onDismissSimAsk)
            }
        }
    }
}

/**
 * The part counter around Send (SPEC-part-counter §4, the owner's changes of 29 Nov 2026): a 3 dp ring at the edge of Send's 48 dp, right against Send's container, which shrinks by [RING_ROOM] to make room; its arc (square ends, owner) fills from 12 o'clock with the current part in `primaryContainer`, the color of a sent message (owner, 29 Nov 2026), over a track in `surfaceContainerHigh`, the field's and a received message's color (owner); from two parts a badge without a ring of its own in `error`, M3's standard badge (owner: every other role is too close to Send and the ring), with their number sits on the ring. Send is drawn over the ring and the badge over both; they are drawn inside Send's place, never measured, so Send and the field never move; they come and go with the theme's motion, and say nothing to a screen reader (Send says the parts).
 *
 * @param counter The count, or null when the text fits comfortably (under 80 % of one part) or is empty: the ring leaves
 * @param send Send, 48 dp, drawn over the ring and under the badge
 */
@Composable
private fun PartRing(counter: Counter?, send: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    // What leaves keeps showing its last count while it goes
    val kept = remember { Kept() }
    if (counter != null) kept.counter = counter
    val shown = counter ?: kept.counter

    val visible = counter != null
    val scale by animateFloatAsState(if (visible) 1f else 0.83f, motion.defaultSpatialSpec(), label = "ringScale")
    val alpha by animateFloatAsState(if (visible) 1f else 0f, motion.defaultEffectsSpec(), label = "ringAlpha")
    val sweep = remember { Animatable(0f) }
    val arcAlpha = remember { Animatable(1f) }
    // The parts the arc shows now; 0 while the ring is away, so it enters straight at the count (a paste is one transition)
    var arcParts by remember { mutableIntStateOf(0) }

    LaunchedEffect(counter?.parts, counter?.fraction) {
        val target = counter ?: run {
            arcParts = 0
            return@LaunchedEffect
        }
        val fast = motion.fastEffectsSpec<Float>()
        val before = arcParts
        arcParts = target.parts
        coroutineScope {
            when {
                before == 0 -> {
                    arcAlpha.snapTo(1f)
                    sweep.snapTo(0f)
                    sweep.animateTo(target.fraction, motion.defaultEffectsSpec())
                }
                // Into the next part: the arc closes, fades and starts again from 0
                target.parts > before -> {
                    sweep.animateTo(1f, fast)
                    arcAlpha.animateTo(0f, fast)
                    sweep.snapTo(0f)
                    arcAlpha.snapTo(1f)
                    sweep.animateTo(target.fraction, fast)
                }
                // Back into the previous part: the arc fades in at its fraction
                target.parts < before -> {
                    arcAlpha.snapTo(0f)
                    sweep.snapTo(target.fraction)
                    arcAlpha.animateTo(1f, fast)
                }
                else -> {
                    // A crossing cut short by more typing leaves the arc faded: back in while it follows
                    if (arcAlpha.value < 1f) launch { arcAlpha.animateTo(1f, fast) }
                    sweep.animateTo(target.fraction, fast)
                }
            }
        }
    }

    Box(Modifier.size(48.dp)) {
        if (shown != null) {
            Box(
                Modifier
                    .matchParentSize()
                    .clearAndSetSemantics {}
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                        // The alpha on the drawing itself, not on an offscreen copy of the layer's square
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                    .drawBehind {
                        // 1 dp more inwards, under Send's edge: two smoothed edges meeting at one radius let the background show between them
                        val stroke = (3.dp + SEAM).toPx()
                        val radius = size.minDimension / 2 - stroke / 2
                        // The rest of the part in the field's (and a received message's) color
                        drawCircle(colors.surfaceContainerHigh, radius, style = Stroke(stroke))
                        val angle = 360f * sweep.value
                        if (angle > 0f) {
                            drawArc(
                                colors.primaryContainer,
                                startAngle = -90f,
                                sweepAngle = angle,
                                useCenter = false,
                                topLeft = center - Offset(radius, radius),
                                size = Size(radius * 2, radius * 2),
                                alpha = arcAlpha.value,
                                style = Stroke(stroke, cap = StrokeCap.Butt),
                            )
                        }
                    },
            )
        }
        send()
        if (shown != null) {
            AnimatedVisibility(
                visible = visible && shown.parts > 1,
                enter = scaleIn(motion.defaultSpatialSpec(), initialScale = 0.5f) + fadeIn(motion.defaultEffectsSpec()),
                exit = scaleOut(motion.defaultSpatialSpec(), targetScale = 0.5f) + fadeOut(motion.defaultEffectsSpec()),
                modifier = Modifier.align(Alignment.TopEnd).offset(2.dp, (-2).dp).clearAndSetSemantics {},
            ) {
                Box(
                    Modifier.height(20.dp).widthIn(min = 20.dp).background(colors.error, CircleShape).padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = shown.parts,
                        transitionSpec = {
                            val up = targetState > initialState
                            (slideInVertically(motion.fastSpatialSpec()) { if (up) it / 2 else -it / 2 } + fadeIn(motion.fastEffectsSpec()))
                                .togetherWith(slideOutVertically(motion.fastSpatialSpec()) { if (up) -it / 2 else it / 2 } + fadeOut(motion.fastEffectsSpec()))
                        },
                        label = "parts",
                    ) { parts ->
                        Text(
                            if (parts > 9) "9+" else parts.toString(),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.onError,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** The last count shown, kept for the exit motion (plain, not state: it is read in the same composition that sets it). */
private class Kept {
    var counter: Counter? = null
}

/** How much Send's container shrinks on each side while the ring shows: 48 dp to 42 dp, the 3 dp ring right against it. */
private val RING_ROOM = 3.dp

/** How far the ring reaches under Send's container, hiding the seam between them. */
private val SEAM = 1.dp

