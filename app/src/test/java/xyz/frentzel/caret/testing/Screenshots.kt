package xyz.frentzel.caret.testing

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import org.junit.Assume.assumeTrue
import xyz.frentzel.caret.ui.design.CaretTheme
import java.io.File

/**
 * Renders a composable in [CaretTheme] and saves it as a PNG in `app/build/screenshots/`, for
 * reviewing the design by eye. Not a golden test: nothing is compared. Runs only with
 * `-Pcaret.screenshots`; otherwise the test is skipped, so the gate stays fast.
 *
 * The test class needs Robolectric with `@GraphicsMode(NATIVE)`, `@ConscryptMode(OFF)`, a
 * phone-sized `@Config(qualifiers = ...)`, and [assumeScreenshots] in a `@BeforeClass`: the compose
 * rule launches an activity before a test body runs, which the gate should not pay for.
 */
fun ComposeContentTestRule.screenshot(
    name: String,
    // Runs once the screen is up, before the capture: to wait for a live session's output.
    beforeCapture: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    assumeScreenshots()
    // On a Surface, as in the app, so text and icons get the theme's content colour.
    setContent { CaretTheme { Surface(color = MaterialTheme.colorScheme.background, content = content) } }
    waitForIdle()
    beforeCapture()
    waitForIdle()
    val dir = File(System.getProperty("caret.screenshotDir") ?: "build/screenshots").apply { mkdirs() }
    val bitmap = onRoot().captureToImage().asAndroidBitmap()
    File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

/**
 * A dialog: it lives in its own window, which a capture of the screen's root doesn't include, so
 * this captures the dialog's window instead.
 */
fun ComposeContentTestRule.dialogScreenshot(name: String, content: @Composable () -> Unit) {
    assumeScreenshots()
    setContent { CaretTheme { Surface(color = MaterialTheme.colorScheme.background) { content() } } }
    saveDialog(name)
}

/**
 * Saves the dialog window now showing (a dialog or a modal sheet) as [name].png. With [cropToSheet],
 * the empty scrim above a bottom sheet is cut off: the capture can't draw the screen behind it.
 */
fun ComposeContentTestRule.saveDialog(name: String, cropToSheet: Boolean = false) {
    assumeScreenshots()
    waitForIdle()
    val dir = File(System.getProperty("caret.screenshotDir") ?: "build/screenshots").apply { mkdirs() }
    val window = onNode(isDialog()).captureToImage().asAndroidBitmap()
    val bitmap = if (!cropToSheet) window else {
        val x = window.width / 2
        val scrim = window.getPixel(x, 0)
        val top = (0 until window.height).firstOrNull { window.getPixel(x, it) != scrim } ?: 0
        Bitmap.createBitmap(window, 0, top, window.width, window.height - top)
    }
    File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

/** Saves the popup now showing (a dropdown menu) as [name].png: popups have their own window too. */
fun ComposeContentTestRule.savePopup(name: String) {
    assumeScreenshots()
    waitForIdle()
    val dir = File(System.getProperty("caret.screenshotDir") ?: "build/screenshots").apply { mkdirs() }
    val bitmap = onNode(isPopup()).captureToImage().asAndroidBitmap()
    File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

/** Renders [content], runs [act] (taps that open a dialog, sheet or menu), then saves what it opened. */
fun ComposeContentTestRule.openedScreenshot(
    name: String,
    act: ComposeContentTestRule.() -> Unit,
    popup: Boolean = false,
    content: @Composable () -> Unit,
) {
    assumeScreenshots()
    setContent { CaretTheme { Surface(color = MaterialTheme.colorScheme.background) { content() } } }
    waitForIdle()
    act()
    if (popup) savePopup(name) else saveDialog(name)
}

/** Skips the caller unless screenshots were asked for. */
fun assumeScreenshots() =
    assumeTrue("screenshots run only with -Pcaret.screenshots", System.getProperty("caret.screenshots") == "true")

/** A Pixel-like phone: 412x915dp at 420dpi. */
const val PHONE = "w412dp-h915dp-xxhdpi"
