@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.conversation

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sh.hnet.messages.R
import sh.hnet.messages.model.Sim
import sh.hnet.messages.phone.Region

/**
 * The SIM menu (SPEC-sim-and-composer §4, board 19): the SIMs in slot order – the name, then "SIM 1, +48 601 234 567" (the number only when the system knows it), the current one checked – the conversation's SIM that is off listed disabled ("SIM 2, off"); then "Default SIM", to Settings › Sending. Opened under the top bar's SIM part, and from Details.
 */
@Composable
fun SimMenu(expanded: Boolean, sim: SimState, onChoose: (Sim) -> Unit, onOpenDefault: () -> Unit, onDismiss: () -> Unit) {
    DropdownMenuPopup(expanded = expanded, onDismissRequest = onDismiss) {
        SimGroup(sim, 0, 2, onChoose)
        Spacer(Modifier.height(MenuDefaults.GroupSpacing))
        DropdownMenuGroup(shapes = MenuDefaults.groupShape(1, 2)) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_default_sim)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_tune), contentDescription = null, modifier = Modifier.size(20.dp)) },
                shape = MenuDefaults.itemShape(0, 1).shape,
                onClick = onOpenDefault,
            )
        }
    }
}

/**
 * The first Send with no SIM to go by (SPEC-sim-and-composer §5): the SIMs above Send, headed "Send with"; a pick sends, Back or a tap outside closes it and nothing is sent.
 */
@Composable
fun SendWithMenu(expanded: Boolean, sim: SimState, onChoose: (Sim) -> Unit, onDismiss: () -> Unit) {
    DropdownMenuPopup(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
            Text(
                stringResource(R.string.title_send_with),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 6.dp),
            )
            SimItems(sim, onChoose)
        }
    }
}

@Composable
private fun SimGroup(sim: SimState, index: Int, count: Int, onChoose: (Sim) -> Unit) {
    DropdownMenuGroup(shapes = MenuDefaults.groupShape(index, count)) {
        SimItems(sim, onChoose)
    }
}

/** The SIMs as menu items, and the one that is off, disabled. */
@Composable
private fun SimItems(sim: SimState, onChoose: (Sim) -> Unit) {
    val context = LocalContext.current
    val listed = sim.sims + listOfNotNull(sim.off)
    listed.forEachIndexed { index, each ->
        val off = each === sim.off
        val selected = !off && each.subId == sim.current?.subId
        val slot = if (each.slot > 0) stringResource(R.string.label_sim_slot, each.slot) else "eSIM"
        val second = when {
            off -> if (each.slot > 0) stringResource(R.string.label_sim_off, each.slot) else stringResource(R.string.label_esim_off)
            each.number != null -> stringResource(R.string.label_sim_slot_number, each.slot, Region.display(context, each.number)).let { if (each.slot > 0) it else "eSIM, ${Region.display(context, each.number)}" }
            else -> slot
        }
        SelectableDropdownMenuItem(
            selected = selected,
            enabled = !off,
            text = { Text(each.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingText = { Text(second, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(painterResource(if (selected) R.drawable.ic_check else R.drawable.ic_sim_card), contentDescription = null, modifier = Modifier.size(20.dp)) },
            shapes = MenuDefaults.itemShape(index, listed.size),
            onClick = { onChoose(each) },
        )
    }
}

/**
 * A SIM's name as the top bar shows it (SPEC-sim-and-composer §11): cut at 12 characters, and with its slot in parentheses when another SIM has the same name.
 */
fun shortSimName(sim: Sim, sims: List<Sim>): String {
    val name = cut(sim.name)
    // Told apart when they read the same once cut (an eSIM, with no slot, as "eSIM")
    if (sims.none { it.subId != sim.subId && cut(it.name) == name }) return name
    return if (sim.slot > 0) "$name (${sim.slot})" else "$name (eSIM)"
}

/** [name] cut at 12 characters (whole characters: an emoji isn't split) with an ellipsis. */
private fun cut(name: String): String {
    if (name.codePointCount(0, name.length) <= 12) return name
    return name.substring(0, name.offsetByCodePoints(0, 12)).trimEnd() + "…"
}
