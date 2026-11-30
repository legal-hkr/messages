package sh.hnet.messages.ui.components

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.dp

/** The height a showing snackbar takes at the bottom of the screen; a page's FAB rises by it (as Calendar's, Dialer's and News'). */
val LocalSnackbarLift = compositionLocalOf { 0.dp }
