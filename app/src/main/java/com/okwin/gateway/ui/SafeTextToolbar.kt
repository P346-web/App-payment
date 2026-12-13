package com.okwin.gateway.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus

@Composable
fun ProvideSafeTextToolbar(content: @Composable () -> Unit) {
  val delegate = LocalTextToolbar.current
  val safe =
    object : TextToolbar {
      override val status: TextToolbarStatus
        get() = delegate.status

      override fun hide() {
        runCatching { delegate.hide() }
      }

      override fun showMenu(
        rect: androidx.compose.ui.geometry.Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
      ) {
        runCatching {
          delegate.showMenu(
            rect,
            onCopyRequested,
            onPasteRequested,
            onCutRequested,
            onSelectAllRequested,
          )
        }
      }
    }
  CompositionLocalProvider(LocalTextToolbar provides safe) {
    content()
  }
}

@Composable
fun rememberClearInputOverlays(): () -> Unit {
  val toolbar = LocalTextToolbar.current
  val focus = LocalFocusManager.current
  val keyboard = LocalSoftwareKeyboardController.current
  return {
    runCatching { toolbar.hide() }
    runCatching { focus.clearFocus(force = true) }
    runCatching { keyboard?.hide() }
  }
}
