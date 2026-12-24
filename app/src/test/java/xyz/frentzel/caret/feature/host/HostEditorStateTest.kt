package xyz.frentzel.caret.feature.host

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.security.KeyPairGenerator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.core.crypto.CredentialVault.CredentialSummary
import xyz.frentzel.caret.ssh.GeneratedKeyAlgorithm
import xyz.frentzel.caret.ssh.KeyImportCertificateTest
import xyz.frentzel.caret.ssh.generateKeyPair
import xyz.frentzel.caret.ssh.opensshPublicKeyLine
import xyz.frentzel.caret.testing.SampleData
import xyz.frentzel.caret.testing.testBackend

class HostEditorStateTest {
    private val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519)
    private val other = generateKeyPair(GeneratedKeyAlgorithm.ED25519)

    private fun testCertificate(publicKeyLine: String): String {
        val ca = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        return KeyImportCertificateTest().signCertificate(publicKeyLine, opensshPublicKeyLine(ca.public), ca.private)
    }

    private fun newForm() = HostEditorState(HostDraft(null, null.formFields()))

    private fun formWith(pem: String) = newForm().apply {
        pickAuthKind(AuthKind.IMPORT_KEY, null)
        importKey(pem)
        runBlocking { parseImportedKey(testBackend.keyFormats) }
    }

    @Test
    fun `a Certificate for another Key is refused, for an imported Key and a saved one`() {
        val wrong = testCertificate(other.publicKeyLine)
        val imported = formWith(key.privateKeyPem)
        imported.pickCertificate(wrong, storedPublicKey = null)
        val saved = newForm().apply { pickAuthKind(AuthKind.STORED_KEY, null) }
        saved.pickCertificate(wrong, storedPublicKey = key.publicKeyLine)
        for (form in listOf(imported, saved)) {
            assertEquals("That Certificate is for a different Key.", form.certificateError)
            assertNull(form.certificate)
            assertFalse(form.certificateTouched)
        }
    }

    @Test
    fun `the right Certificate is taken, and dropped with its Key`() {
        val form = formWith(key.privateKeyPem)
        val certificate = testCertificate(key.publicKeyLine)
        form.pickCertificate("$certificate\n", storedPublicKey = null)
        assertNull(form.certificateError)
        assertEquals(certificate, form.certificate)

        form.importKey(other.privateKeyPem)
        runBlocking { form.parseImportedKey(testBackend.keyFormats) }
        assertNull(form.certificate)
        assertTrue(form.certificateDropped)
    }

    @Test
    fun `a Certificate needs a Key, and must be one`() {
        val form = newForm().apply { pickAuthKind(AuthKind.IMPORT_KEY, null) }
        form.pickCertificate(testCertificate(key.publicKeyLine), storedPublicKey = null)
        assertEquals("Load the Private Key first.", form.certificateError)
        form.pickCertificate(key.publicKeyLine, storedPublicKey = null)
        assertEquals("Not an OpenSSH Certificate", form.certificateError)
    }

    @Test
    fun `what is written to disk holds no secret`() {
        val form = formWith(key.privateKeyPem).apply {
            hostname = "prod.example.com"
            password = "hunter2"
            enterPassphrase("open sesame")
            generatedKey = other
        }
        val bytes = ByteArrayOutputStream().also { ObjectOutputStream(it).writeObject(form.draft()) }.toByteArray()
        val written = String(bytes, Charsets.ISO_8859_1)
        assertTrue(written.contains("prod.example.com"))
        for (secret in listOf("hunter2", "open sesame", "PRIVATE KEY")) assertFalse(secret, written.contains(secret))
        val restored = HostEditorState(ObjectInputStream(ByteArrayInputStream(bytes)).readObject() as HostDraft)
        assertEquals("prod.example.com", restored.hostname)
        assertEquals(AuthKind.IMPORT_KEY, restored.authKind)
    }

    @Test
    fun `an edited server keeps its Password until a new one is typed`() {
        val host = SampleData.hosts.first()
        val form = HostEditorState(HostDraft(host.id, host.formFields()))
        form.describe(1, CredentialSummary(CredentialType.PASSWORD, null, true, false, null))
        assertFalse(form.hasUnsavedChanges(host))
        assertTrue(form.keepExistingCredential && form.canSave(emptyList()))
        form.password = "new"
        assertTrue(form.hasUnsavedChanges(host))
        assertFalse(form.keepExistingCredential)
    }

    @Test
    fun `a Certificate for a Security Key says it is not supported`() {
        assertEquals(
            "Caret can't sign in with a Certificate for a Security Key yet.",
            certificateProblem("sk-ssh-ed25519-cert-v01@openssh.com AAAA me", "sk-ssh-ed25519@openssh.com AAAA"),
        )
        assertEquals("Not an OpenSSH Certificate", certificateProblem("hello", null))
    }
}
