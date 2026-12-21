package xyz.frentzel.caret.feature.nav

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * There is no Tools hub, because a destination should land on content and not a directory of links:
 * key enrolment is per-host and sits in the host editor.
 *
 * Keys is still a destination because it lands on content (the key list), and a stored key is no
 * longer a per-host enrolment: it is an asset that outlives its hosts and can exist without one.
 */
enum class AppDestination(val label: String, val icon: ImageVector) {
    HOSTS("Hosts", Icons.Outlined.Dns),
    SESSIONS("Sessions", Icons.Outlined.Terminal),
    KEYS("Keys", Icons.Outlined.VpnKey),
    SETTINGS("Settings", Icons.Outlined.Settings),
}

/**
 * Anything pushed on top pops first, then any peer destination falls back to Hosts in one step.
 * `null` at the true root, where the caller lets the system finish the Activity.
 */
fun popNav(
    destination: AppDestination,
    subStack: List<String>
): Pair<AppDestination, List<String>>? =
    when {
        subStack.isNotEmpty() -> destination to subStack.dropLast(1)
        destination != AppDestination.HOSTS -> AppDestination.HOSTS to emptyList()
        else -> null
    }

fun isNavAtRoot(destination: AppDestination, subStack: List<String>): Boolean =
    destination == AppDestination.HOSTS && subStack.isEmpty()
