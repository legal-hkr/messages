package sh.hnet.messages.ui.components

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope

/** The shell's snackbars, for a page that tells something without a host of its own ("No app can open this."). */
val LocalSnackbars = staticCompositionLocalOf { SnackbarHostState() }

/** The shell's scope, for a snackbar with Undo that outlives the page it was asked from (a block from a conversation that is left). */
val LocalMessageScope = staticCompositionLocalOf<CoroutineScope> { MainScope() }

/** How far above the bottom the shell's snackbars show: raised by a page that covers the bottom with its own controls (the viewer's toolbar). */
val LocalSnackbarRaise = staticCompositionLocalOf { mutableStateOf(0.dp) }
