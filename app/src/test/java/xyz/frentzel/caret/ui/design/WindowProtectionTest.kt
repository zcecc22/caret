package xyz.frentzel.caret.ui.design

import android.Manifest
import android.app.Application
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.window.DialogWindowProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class WindowProtectionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val Window.isSecure get() = attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    // SYSTEM_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS: there is no public getter.
    private val Window.hidesOverlays: Boolean
        get() {
            val flags = WindowManager.LayoutParams::class.java.getField("privateFlags").getInt(attributes)
            return flags and (1 shl 19) != 0
        }

    private fun dialogWindow(secure: Boolean): Window {
        // As on a phone, where the install grants it.
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        var view: View? = null
        compose.setContent {
            CaretTheme {
                AlertDialog(
                    onDismissRequest = {},
                    confirmButton = {},
                    text = { view = LocalView.current; Text("body") },
                    secure = secure,
                )
            }
        }
        compose.waitForIdle()
        return (view!!.parent as DialogWindowProvider).window
    }

    @Test
    fun `a dialog with a secret keeps out of screenshots, and off overlays`() {
        val window = dialogWindow(secure = true)
        assertEquals(true, window.isSecure)
        assertEquals(true, window.hidesOverlays)
    }

    @Test
    fun `any other dialog can be captured, but not drawn over`() {
        val window = dialogWindow(secure = false)
        assertEquals(false, window.isSecure)
        assertEquals(true, window.hidesOverlays)
    }

    @Test
    fun `a screen is secure for as long as one of its secrets shows`() {
        var first by mutableStateOf(true)
        var second by mutableStateOf(true)
        compose.setContent {
            if (first) SecureWindow()
            if (second) SecureWindow()
        }
        val window = compose.activity.window
        compose.waitForIdle()
        assertEquals(true, window.isSecure)
        first = false
        compose.waitForIdle()
        assertEquals(true, window.isSecure)
        second = false
        compose.waitForIdle()
        assertEquals(false, window.isSecure)
    }
}
