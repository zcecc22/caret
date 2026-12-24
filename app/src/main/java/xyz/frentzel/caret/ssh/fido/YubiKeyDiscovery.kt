package xyz.frentzel.caret.ssh.fido

import androidx.activity.ComponentActivity
import com.yubico.yubikit.android.YubiKitManager
import com.yubico.yubikit.android.transport.nfc.NfcConfiguration
import com.yubico.yubikit.android.transport.nfc.NfcNotAvailable
import com.yubico.yubikit.android.transport.usb.UsbConfiguration
import com.yubico.yubikit.core.YubiKeyDevice
import com.yubico.yubikit.core.fido.FidoConnection
import com.yubico.yubikit.core.smartcard.SmartCardConnection
import com.yubico.yubikit.fido.ctap.Ctap2Session
import kotlin.coroutines.resume
import java.io.Closeable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Finds a security key for [SecurityKeyGate], on USB (Android asks for permission the first time)
 * or NFC (reader mode, which needs [activity] in the foreground). Discovery runs only while an
 * operation waits for a key or uses one, and stops when it ends.
 */
class YubiKeyDiscovery(private val activity: ComponentActivity) : AuthenticatorSource {
    private val manager by lazy { YubiKitManager(activity) }

    override suspend fun open(): Authenticator {
        val device = withContext(Dispatchers.Main) { awaitDevice() }
        return openOrClose(onFailure = { withContext(Dispatchers.Main) { stop() } }) { connect(device) }
    }

    private suspend fun awaitDevice(): YubiKeyDevice = suspendCancellableCoroutine { continuation ->
        val deliver = { device: YubiKeyDevice -> if (continuation.isActive) continuation.resume(device) }
        manager.startUsbDiscovery(UsbConfiguration().handlePermissions(true)) { deliver(it) }
        try {
            manager.startNfcDiscovery(NfcConfiguration().disableNfcDiscoverySound(false), activity) { deliver(it) }
        } catch (_: NfcNotAvailable) {
            // No NFC, or it's switched off: USB still works.
        }
        continuation.invokeOnCancellation { activity.runOnUiThread { stop() } }
    }

    private fun connect(device: YubiKeyDevice): Authenticator {
        val session = if (device.supportsConnection(FidoConnection::class.java)) {
            device.openConnection(FidoConnection::class.java).let { connection ->
                runCatching { Ctap2Session(connection) }.onFailure { connection.close() }.getOrThrow()
            }
        } else {
            device.openConnection(SmartCardConnection::class.java).let { connection ->
                runCatching { Ctap2Session(connection) }.onFailure { connection.close() }.getOrThrow()
            }
        }
        return YubiKitAuthenticator(session) { activity.runOnUiThread { stop() } }
    }

    private fun stop() {
        manager.stopUsbDiscovery()
        manager.stopNfcDiscovery(activity)
    }
}

/**
 * [open]s a connection on an IO thread. Opening can't be interrupted, so one that finishes after the
 * caller was cancelled is closed here: the caller never sees it. [onFailure] runs then too, which
 * takes [NonCancellable] because a cancelled coroutine can't switch threads any more.
 */
internal suspend fun <T : Closeable> openOrClose(onFailure: suspend () -> Unit, open: () -> T): T {
    var opened: T? = null
    try {
        return withContext(Dispatchers.IO) { open().also { opened = it } }
    } catch (e: Throwable) {
        withContext(NonCancellable) {
            withContext(Dispatchers.IO) { runCatching { opened?.close() } }
            onFailure()
        }
        throw e
    }
}
