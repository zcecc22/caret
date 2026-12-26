package xyz.frentzel.caret.ui.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy

/**
 * Material's AlertDialog with Caret's text colour: Material sets a dialog's body in
 * onSurfaceVariant, which is dim_0 here and only 2.7:1 on the dialog's bg_1 (below even the 3:1
 * for large text). The body is onSurface (fg_0) instead. Every dialog uses this one, not
 * Material's (enforced by tools/check-invariants.sh). No other app can draw over it, and with
 * [secure], for a dialog that takes a secret, it stays out of screenshots. The body scrolls:
 * Material cuts off what a small or sideways screen can't show, input fields included.
 */
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = MaterialTheme.colorScheme.onSurface,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    secure: Boolean = false,
) = androidx.compose.material3.AlertDialog(
    onDismissRequest = onDismissRequest,
    confirmButton = {
        HideOverlays()
        confirmButton()
    },
    modifier = modifier,
    dismissButton = dismissButton,
    icon = icon,
    title = title,
    text = text?.let { body -> { Box(Modifier.verticalScroll(rememberScrollState())) { body() } } },
    shape = shape,
    containerColor = containerColor,
    iconContentColor = iconContentColor,
    titleContentColor = titleContentColor,
    textContentColor = textContentColor,
    tonalElevation = tonalElevation,
    properties = DialogProperties(securePolicy = if (secure) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit),
)

/** Colours for a dialog button whose action destroys something: the error colour, as in menus. */
@Composable
fun destructiveButtonColors() = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
