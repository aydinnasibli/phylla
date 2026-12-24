// Types the reader screen and its sheets share.
package com.aydinnasibli.phylla.reader

import com.aydinnasibli.phylla.core.library.ReaderSettings

/** The reader's own window (dp) and the safe-area insets around it (dp): where the page lays its text out. */
data class Area(val width: Float, val height: Float, val top: Float, val bottom: Float, val left: Float, val right: Float)

enum class LookupKind { DEFINE, TRANSLATE }

/** A definition or translation asked for from the selection menu. */
data class LookupRequest(val kind: LookupKind, val text: String)

/** A Display panel slider moved (`done` false) or was released (`done` true): the change to the settings it makes. */
typealias SlideHandler = (patch: (ReaderSettings) -> ReaderSettings, done: Boolean) -> Unit
