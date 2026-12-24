package xyz.frentzel.caret.feature.session

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import xyz.frentzel.caret.ssh.SshConnection

/**
 * "Start logging": returns the action, which takes the session's id, asks where to save and then logs
 * that session. The id is saved state, not the connection remembered: the file picker is another
 * activity, and rotating the phone in it recreates this one. Whether a session is logging lives on
 * [SshConnection.isLogging].
 */
@Composable
internal fun rememberSessionLogStarter(connectionOf: (Long) -> SshConnection?): (Long) -> Unit {
    val context = LocalContext.current
    var pickingFor by rememberSaveable { mutableStateOf<Long?>(null) }
    // "text/plain" makes SAF append .txt to the suggested name; octet-stream keeps ".log".
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val connection = pickingFor?.let(connectionOf)
        pickingFor = null
        if (uri == null || connection == null) return@rememberLauncherForActivityResult
        val out = runCatching { context.contentResolver.openOutputStream(uri, "wa") }.getOrNull()
        if (out == null) {
            context.toast("Couldn't open that File for logging.")
        } else {
            connection.startLogging(out) { context.toast("Couldn't write the Session log. Logging stopped.") }
        }
    }
    return { sessionId ->
        pickingFor = sessionId
        picker.launch("caret-session.log")
    }
}

/** From any thread: a write fails on the one reading the session. */
private fun Context.toast(message: String) {
    val app = applicationContext
    ContextCompat.getMainExecutor(app).execute { Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
}
