package xyz.frentzel.caret.ssh

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

/**
 * Ends every Signature approval period of [gate] when the screen goes off, so whoever turns it back
 * on must answer the next prompt. `ACTION_SCREEN_OFF` is a protected broadcast: only the system
 * sends it, and it is delivered only to receivers registered at runtime, like this one.
 */
fun forgetApprovalsOnScreenOff(context: Context, gate: SignatureGate) {
    ContextCompat.registerReceiver(
        context,
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = gate.forgetApprovals()
        },
        IntentFilter(Intent.ACTION_SCREEN_OFF),
        ContextCompat.RECEIVER_NOT_EXPORTED,
    )
}
