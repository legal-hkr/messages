package sh.hnet.messages.ui.components

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

/** The shell's snackbars, for a page that tells something without a host of its own ("No app can open this."). */
val LocalSnackbars = staticCompositionLocalOf { SnackbarHostState() }

/** How far above the bottom the shell's snackbars show: raised by a page that covers the bottom with its own controls (the viewer's toolbar). */
val LocalSnackbarRaise = staticCompositionLocalOf { mutableStateOf(0.dp) }
