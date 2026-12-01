package sh.hnet.messages.ui.components

import sh.hnet.messages.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.Crossfade
import androidx.annotation.StringRes
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** The room a list keeps under its last row for a [MainActionButton] over it (as Dialer's). */
val MAIN_ACTION_CLEARANCE = 88.dp

/** Where a screen's main action stands (Dialer's): centred at the bottom, over the system's navigation bar, 16 dp from the edges and risen above a showing snackbar ([LocalSnackbarLift]). */
@Composable
fun Modifier.mainActionPlace(): Modifier {
    val lift by animateDpAsState(LocalSnackbarLift.current, MaterialTheme.motionScheme.defaultSpatialSpec())
    return navigationBarsPadding().padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + lift.coerceAtLeast(0.dp))
}

/**
 * A screen's main action as a pill centred at the bottom with its icon and its words (the owner, 1 Dec 2026; decisions-m3 item 9), copied from Dialer: M3's extended FAB in its full shape, always expanded, on primaryContainer. The caller aligns it (`Alignment.BottomCenter` with [mainActionPlace]) and keeps [MAIN_ACTION_CLEARANCE] under its list's last row.
 */
@Composable
fun MainActionButton(@DrawableRes icon: Int, text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        icon = { Icon(painterResource(icon), contentDescription = null) },
        text = { Text(text) },
        shape = CircleShape,
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        modifier = modifier,
    )
}

/** One choice of a [MainActionMenu]. */
class MainActionItem(@param:DrawableRes val icon: Int, @param:StringRes val label: Int, val onClick: () -> Unit)

/**
 * A screen's main action that offers a choice (Dialer's, kept in step: the owner, 1 Dec 2026 – the pill unfolds into its choices): the [MainActionButton] pill as the button of M3's FAB menu, its icon turning into Close while open, the choices centred above it. Back or a choice closes it.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MainActionMenu(@DrawableRes icon: Int, text: String, items: List<MainActionItem>, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(expanded) { expanded = false }
    FloatingActionButtonMenu(
        expanded = expanded,
        horizontalAlignment = Alignment.CenterHorizontally,
        // M3's menu keeps 16 dp of its own under the button on top of mainActionPlace's 16 dp: moved down by it, the pill stands where MainActionButton does
        modifier = modifier.offset(y = 16.dp),
        button = {
            ExtendedFloatingActionButton(
                onClick = { expanded = !expanded },
                icon = {
                    Crossfade(expanded, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()) { open ->
                        Icon(painterResource(if (open) R.drawable.ic_close else icon), contentDescription = if (open) stringResource(R.string.button_close) else null)
                    }
                },
                text = { Text(text) },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
            )
        },
    ) {
        items.forEach { item ->
            FloatingActionButtonMenuItem(
                onClick = {
                    expanded = false
                    item.onClick()
                },
                icon = { Icon(painterResource(item.icon), contentDescription = null) },
                text = { Text(stringResource(item.label)) },
            )
        }
    }
}

/**
 * Scrolling for a long group of an Expressive menu (Dialer's and Contacts' `menuScroll`, kept in step: the countries of a country rule), given as that `DropdownMenuGroup`'s `modifier`: a long group's rows past about 8192 px took no taps when the whole menu scrolled (the family's long-menu note).
 */
@Composable
fun Modifier.menuScroll(): Modifier = verticalScroll(rememberScrollState())
