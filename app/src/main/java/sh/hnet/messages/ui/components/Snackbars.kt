package sh.hnet.messages.ui.components

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.staticCompositionLocalOf

/** The shell's snackbars, for a page that tells something without a host of its own ("No app can open this."). */
val LocalSnackbars = staticCompositionLocalOf { SnackbarHostState() }
