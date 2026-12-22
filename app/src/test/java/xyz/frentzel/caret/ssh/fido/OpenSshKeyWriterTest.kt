package xyz.frentzel.caret.ssh.fido

import com.hierynomus.sshj.userauth.fido.SecurityKeyPrivateKey
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.frentzel.caret.ssh.loadSecurityKey
import xyz.frentzel.caret.ssh.publicKeyLineOf
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

class OpenSshKeyWriterTest {
    @get:Rule
    val dir = TemporaryFolder()

    private val authenticator = SoftwareAuthenticator()

    private fun identity(line: String) = line.trim().split(" ").take(2)

    @Test
    fun `a written key file loads in sshj with its key handle, application and flags`() {
        for (type in listOf(SK_ED25519, SK_ECDSA)) {
            val credential = authenticator.create(type, rpId = "ssh:work")
            val file = credential.keyFile(SK_FLAG_USER_PRESENCE or SK_FLAG_RESIDENT)
            val private = loadSecurityKey(file, null, null).private as SecurityKeyPrivateKey
            assertEquals(type, private.keyTypeName)
            assertEquals("ssh:work", private.application)
            assertEquals((SK_FLAG_USER_PRESENCE or SK_FLAG_RESIDENT).toByte(), private.flags)
            assertEquals(credential.id.toList(), private.keyHandle.toList())
            assertEquals(identity(credential.publicKeyLine()), identity(publicKeyLineOf(file, null)))
        }
    }

    @Test
    fun `ssh-keygen reads the written key file and prints the same public key`() {
        val sshKeygen = listOf("/usr/bin/ssh-keygen", "/bin/ssh-keygen").map(::File).firstOrNull { it.canExecute() }
        assumeTrue("ssh-keygen is not installed", sshKeygen != null)
        for (type in listOf(SK_ED25519, SK_ECDSA)) {
            val credential = authenticator.create(type)
            val file = dir.newFile()
            file.writeText(credential.keyFile())
            Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
            val process = ProcessBuilder(sshKeygen!!.path, "-y", "-f", file.path).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            assertEquals(true, process.waitFor(10, TimeUnit.SECONDS))
            assertEquals(output, 0, process.exitValue())
            assertEquals(identity(credential.publicKeyLine()), identity(output))
        }
    }
}
