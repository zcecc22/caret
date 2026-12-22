package xyz.frentzel.caret.ssh.fido

import com.hierynomus.sshj.userauth.fido.SecurityKeyPrivateKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.ssh.loadSecurityKey

class ResidentKeyImportTest {
    private val authenticator = SoftwareAuthenticator()
    private val gate = SecurityKeyGate(5_000)
    private var screen: SecurityKeyScreen? = null

    @After
    fun tearDown() {
        screen?.close()
    }

    @Test
    fun `the resident SSH keys come back as key files, and website passkeys are left out`() {
        screen = SecurityKeyScreen(gate, authenticator, listOf("123456"))
        val ed = authenticator.create(SK_ED25519, resident = true, userName = "alice")
        val ec = authenticator.create(SK_ECDSA, rpId = "ssh:work", resident = true)
        authenticator.create(SK_ECDSA, rpId = "example.com", resident = true, userName = "web")
        authenticator.create(SK_ED25519, resident = false)

        val found = downloadResidentKeys(gate, "security key").associateBy { it.application + "/" + it.type }

        assertEquals(setOf("ssh:/$SK_ED25519", "ssh:work/$SK_ECDSA"), found.keys)
        val alice = found.getValue("ssh:/$SK_ED25519")
        assertEquals(ed.publicKeyLine("alice"), alice.publicKeyLine)
        assertEquals(ec.publicKeyLine("ssh:work"), found.getValue("ssh:work/$SK_ECDSA").publicKeyLine)
        val private = loadSecurityKey(alice.privateKeyText, null, null).private as SecurityKeyPrivateKey
        assertEquals((SK_FLAG_USER_PRESENCE or SK_FLAG_RESIDENT).toByte(), private.flags)
        assertEquals(ed.id.toList(), private.keyHandle.toList())
        assertEquals(1, screen!!.prompts.count { it is SecurityKeyPrompt.Pin })
    }

    @Test
    fun `a key without credential management says why`() {
        screen = SecurityKeyScreen(gate, SoftwareAuthenticator(supportsCredentialManagement = false))
        val e = runCatching { downloadResidentKeys(gate, "security key") }.exceptionOrNull()
        assertTrue("$e", e is SecurityKeyFailed && e.message!!.contains("credential management"))
    }

    @Test
    fun `a COSE key of a type OpenSSH doesn't use is skipped`() {
        val rsa = mapOf(1 to 3, 3 to -257, -1 to ByteArray(256), -2 to ByteArray(3))
        assertNull(residentKeyOf(ResidentCredential("ssh:", ByteArray(16), rsa, null)))
    }
}
