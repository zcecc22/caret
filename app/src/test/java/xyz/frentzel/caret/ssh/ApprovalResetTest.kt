package xyz.frentzel.caret.ssh

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class ApprovalResetTest {
    @Test
    fun `the screen going off ends every approval period`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val gate = SignatureGate()
        forgetApprovalsOnScreenOff(context, gate)
        val asked = AtomicInteger(0)
        val serving = launch(Dispatchers.Default) { gate.serve { p -> if (p.title != "probe") asked.incrementAndGet(); true } }
        while (gate.confirm(Any(), SignPrompt("probe", "")) != null) delay(5)
        val approval = SignApproval(gate, "laptop", identity = "1/0/300", windowMs = 300_000)
        val prompt = SignPrompt("Authentication Request", "a")
        suspend fun sign() = async(Dispatchers.IO) { gate.approve(approval, Any(), "login a", prompt) }.await()

        sign(); sign()
        assertEquals(1, asked.get())
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(context.mainLooper).idle()
        sign()
        assertEquals(2, asked.get())
        serving.cancelAndJoin()
    }
}
