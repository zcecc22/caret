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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Finds a security key for [SecurityKeyGate], on USB (Android asks for permission the first time)
 * or NFC (reader mode, which needs [activity] in the foreground). Discovery runs only while an
 * operation waits for a key or uses one, and stops when it ends.
 */
class YubiKeyDiscovery(private val activity: ComponentActivity) : AuthenticatorSource {
    private val manager by lazy { YubiKitManager(activity) }

    override suspend fun open(): Authenticator {
        val device = withContext(Dispatchers.Main) { awaitDevice() }
        return try {
            withContext(Dispatchers.IO) { connect(device) }
        } catch (e: Throwable) {
            withContext(Dispatchers.Main) { stop() }
            throw e
        }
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
