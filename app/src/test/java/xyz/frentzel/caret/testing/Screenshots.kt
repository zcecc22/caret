package xyz.frentzel.caret.testing

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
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

/** Skips the caller unless screenshots were asked for. */
fun assumeScreenshots() =
    assumeTrue("screenshots run only with -Pcaret.screenshots", System.getProperty("caret.screenshots") == "true")

/** A Pixel-like phone: 412x915dp at 420dpi. */
const val PHONE = "w412dp-h915dp-xxhdpi"
