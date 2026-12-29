package xyz.frentzel.caret.feature.nav

import java.io.Serializable

/**
 * Caret's navigation: Home is the root, and every other screen is pushed on one stack. There are no
 * tabs; Keys and Settings open from Home's top bar like any other screen. [Serializable], so the
 * stack survives as saved state.
 */
sealed interface Screen : Serializable {
    data object Home : Screen

    /** The server editor; a null [hostId] adds a new one. */
    data class EditServer(val hostId: Long?) : Screen

    /**
     * Pushed onto whichever screen opened the session, so back returns there with no rule of its own.
     * It names no session: the terminal switches between them without navigating.
     */
    data object Terminal : Screen

    data object Keys : Screen

    /** One Key's [SignatureRecord][xyz.frentzel.caret.ssh.SignatureRecord]s, by its fingerprint. */
    data class SignatureHistory(val fingerprint: String, val keyLabel: String) : Screen

    /** What one open Session signed; [name] is how the terminal calls it. */
    data class SessionSignatures(val sessionId: Long, val name: String) : Screen

    /** Replacing the Keys that sign in to servers; [keyId] is the Key it starts on, null for a pasted File. */
    data class InstallKeys(val keyId: Long?) : Screen

    data object Settings : Screen
}

/** The stack after one back step, or `null` at Home, where the system should finish the Activity. */
fun popNav(stack: List<Screen>): List<Screen>? = if (stack.isEmpty()) null else stack.dropLast(1)

fun isNavAtRoot(stack: List<Screen>): Boolean = stack.isEmpty()

/** [stack] with [screen] pushed, unless it is already on top: a second tap must not stack it twice. */
fun pushNav(stack: List<Screen>, screen: Screen): List<Screen> =
    if (stack.lastOrNull() == screen) stack else stack + screen
