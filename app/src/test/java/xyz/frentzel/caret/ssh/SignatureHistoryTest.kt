package xyz.frentzel.caret.ssh

import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.frentzel.caret.ssh.sign.JcaSigner
import xyz.frentzel.caret.ssh.sign.SshSigner
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.testing.newEcKeyPair

class SignatureHistoryTest {
    @get:Rule
    val dir = TemporaryFolder()

    private val file get() = File(dir.root, "signature_history")
    private var now = 1_000L
    private fun history(limit: Int = 500) = SignatureHistory(file, limit) { now++ }
    private val signer = newEcKeyPair().let { JcaSigner(it.private, SshPublicKey.of(it.public)) }
    private val laptop = signer.publicKey
    private val deploy = SshPublicKey.of(newEcKeyPair().public)

    @Test
    fun `what is recorded is there after a restart, newest first`() {
        history().run {
            record(laptop, "Authentication to alice@nas:22", null, true)
            record(laptop, "\"odd\tname\n%\"", "nas", false, "git commit -m\ta\nb%")
        }
        assertEquals(
            listOf(
                SignatureRecord(laptop.sha256Fingerprint, 1_001, "\"odd\tname\n%\"", "nas", false, command = "git commit -m\ta\nb%"),
                SignatureRecord(laptop.sha256Fingerprint, 1_000, "Authentication to alice@nas:22", null, true),
            ),
            history().load(),
        )
    }

    @Test
    fun `the oldest go first, and a run of the same request takes one line`() {
        val history = history(limit = 3)
        repeat(5) { history.record(laptop, "Git data", "nas", true) }
        assertEquals(listOf(5 to 1_004L), history.load().map { it.count to it.atMillis })
        history.record(laptop, "Git data", "nas", false)
        history.record(laptop, "Git data", "box", true)
        history.record(deploy, "Git data", "box", true)
        assertEquals(listOf("box", "box", "nas"), history.load().map { it.requestedBy })
        assertEquals(3, history(limit = 3).load().size)
    }

    @Test
    fun `a Session's Signatures are told apart while Caret runs, and not after`() {
        val history = history()
        history.forSession(1).record(laptop, "Git data", "nas", true)
        history.forSession(2).record(laptop, "Git data", "nas", true)
        history.record(laptop, "Git data", "nas", true)
        assertEquals(listOf(null, 2L, 1L), history.load().map { it.session })
        assertEquals(listOf(null, null, null), history().load().map { it.session })
    }

    @Test
    fun `a deleted Key's entries go, the others stay`() = runTest(UnconfinedTestDispatcher()) {
        val history = history()
        history.record(laptop, "a", null, true)
        history.record(deploy, "b", null, true)
        val keys = MutableSharedFlow<Set<String>>()
        val following = launch { history.followKeys(keys) }
        keys.emit(setOf(laptop.sha256Fingerprint, deploy.sha256Fingerprint))
        assertEquals(2, history.load().size)
        keys.emit(setOf(deploy.sha256Fingerprint))
        assertEquals(listOf("b"), history().load().map { it.purpose })
        following.cancel()
        // Deleted while nothing followed: caught at the next start.
        val again = launch { history.followKeys(keys) }
        keys.emit(emptySet())
        assertEquals(emptyList<SignatureRecord>(), history().load())
        again.cancel()
    }

    @Test
    fun `a damaged or unwritable file never stops a Signature`() {
        file.writeText("garbage\n1\t2\t3\n")
        assertEquals(emptyList<SignatureRecord>(), history().load())
        val nowhere = SignatureHistory(File(dir.root, "missing/history"))
        val data = byteArrayOf(1)
        assertEquals(true, xyz.frentzel.caret.ssh.sign.verifySshSignature(laptop, data, signer.recordedIn(nowhere, "x", null).sign("ecdsa-sha2-nistp256", data)))
        assertEquals(1, nowhere.load().size)
    }

    @Test
    fun `a Signature that failed is recorded as not signed`() {
        val history = history()
        val refusing = object : SshSigner by signer {
            override fun sign(algorithm: String, data: ByteArray) = throw SignatureRefused(SignRefusal.DECLINED)
        }
        assertThrows(SignatureRefused::class.java) { refusing.recordedIn(history, "x", "nas").sign("ecdsa-sha2-nistp256", ByteArray(1)) }
        assertFalse(history.load().single().signed)
    }
}
