package xyz.frentzel.caret.ui.design

import android.Manifest
import android.content.pm.PackageManager
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import java.util.WeakHashMap

// Main thread only. Two can overlap: a screen sliding out while the next one slides in.
private val secureCounts = WeakHashMap<Window, Int>()

private fun Window.countSecure(change: Int) {
    val count = (secureCounts[this] ?: 0) + change
    secureCounts[this] = count
    if (count > 0) addFlags(WindowManager.LayoutParams.FLAG_SECURE) else clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

/**
 * Keeps the screen out of screenshots, recordings and casts while this is composed: beside any field
 * that takes a Password, Passphrase or Private Key. A dialog has its own window: use [AlertDialog]'s
 * `secure` there. tools/check-invariants.sh checks that every such field has one or the other.
 */
@Composable
fun SecureWindow() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        window.countSecure(1)
        onDispose { window.countSecure(-1) }
    }
}

/** Keeps other apps from drawing over this dialog, so none can disguise what a button agrees to. */
@Composable
internal fun HideOverlays() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    // Granted at install. The call throws without it, and a dialog that crashes protects nobody.
    val allowed = LocalContext.current.checkSelfPermission(Manifest.permission.HIDE_OVERLAY_WINDOWS) == PackageManager.PERMISSION_GRANTED
    if (allowed) SideEffect { window.setHideOverlayWindows(true) }
}
