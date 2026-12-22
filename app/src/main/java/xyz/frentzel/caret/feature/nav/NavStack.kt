package xyz.frentzel.caret.feature.nav

/**
 * Caret's navigation: Home is the root, and every other screen is pushed on one stack of screen
 * names ("settings", "keys", "addEdit", "terminal", …). There are no tabs; Keys and Settings open
 * from Home's top bar like any other screen.
 */

/** The stack after one back step, or `null` at Home, where the system should finish the Activity. */
fun popNav(stack: List<String>): List<String>? = if (stack.isEmpty()) null else stack.dropLast(1)

fun isNavAtRoot(stack: List<String>): Boolean = stack.isEmpty()

/** [stack] with [screen] pushed, unless it is already on top: a second tap must not stack it twice. */
fun pushNav(stack: List<String>, screen: String): List<String> =
    if (stack.lastOrNull() == screen) stack else stack + screen
