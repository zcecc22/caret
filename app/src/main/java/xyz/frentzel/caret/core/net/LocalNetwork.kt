package xyz.frentzel.caret.core.net

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.net.InetAddress

private val IPV4 = Regex("""(\d{1,3})\.(\d{1,3})\.\d{1,3}\.\d{1,3}""")
private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".internal", ".home.arpa")

/** Whether Android 17's permission covers [host], from the text alone. Loopback isn't covered. */
internal fun looksLocal(host: String): Boolean {
    val name = host.trim().removePrefix("[").removeSuffix("]").substringBefore('%').removeSuffix(".").lowercase()
    IPV4.matchEntire(name.removePrefix("::ffff:"))?.let { match ->
        val (a, b) = match.destructured.toList().map(String::toInt)
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) || (a == 100 && b in 64..127)
    }
    if (':' in name) {
        val first = name.substringBefore(':').toIntOrNull(16) ?: return false
        return first and 0xffc0 == 0xfe80 || first and 0xfe00 == 0xfc00
    }
    if (name.isEmpty() || name == "localhost") return false
    return '.' !in name || LOCAL_SUFFIXES.any(name::endsWith)
}

/** [looksLocal], or a name that resolves to such an address. Blocking. */
internal fun resolvesLocal(host: String): Boolean =
    looksLocal(host) || runCatching { InetAddress.getAllByName(host).any { looksLocal(it.hostAddress.orEmpty()) } }.getOrDefault(false)

/** From Android 17, connections to the local network go unanswered without this permission. */
internal fun localNetworkBlocked(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 37 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED

/**
 * Asks for the local network, or opens Caret's page in the system settings once Android has stopped
 * asking. shouldShowRequestPermissionRationale alone can't tell that from never having asked, so it
 * is read on both sides of the request.
 */
@Composable
internal fun rememberLocalNetworkRequest(activity: ComponentActivity): () -> Unit {
    if (Build.VERSION.SDK_INT < 37) return {}
    val permission = Manifest.permission.ACCESS_LOCAL_NETWORK
    var couldAskAgain by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && !couldAskAgain && !activity.shouldShowRequestPermissionRationale(permission)) {
            activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)),
            )
        }
    }
    return {
        couldAskAgain = activity.shouldShowRequestPermissionRationale(permission)
        launcher.launch(permission)
    }
}
