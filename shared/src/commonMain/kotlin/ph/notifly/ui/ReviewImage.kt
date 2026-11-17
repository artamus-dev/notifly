package ph.notifly.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.window.DialogProperties

/** The shared loan image held in memory for [handle], or null once released or after process death. */
expect fun reviewImageBitmap(handle: String): ImageBitmap?

/** Drops the in-memory image for [handle]; a no-op when another image has replaced it. */
expect fun releaseReviewImage(handle: String)

/** A full-screen dialog drawn behind the system bars; the platforms name this option differently. */
expect fun edgeToEdgeDialogProperties(): DialogProperties

/** Matches the system bar icons to the surface of an [edgeToEdgeDialogProperties] dialog; call it inside the dialog. */
@Composable
expect fun EdgeToEdgeDialogBars()
