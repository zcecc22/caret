package xyz.frentzel.caret.feature.keys

import org.junit.Assert.assertEquals
import org.junit.Test

class ResidentKeyLinesTest {
    @Test
    fun `a user name titles the row, and the default application isn't repeated`() {
        assertEquals("alice" to "sk-ssh-ed25519", residentKeyLines("alice", "ssh:", "sk-ssh-ed25519@openssh.com"))
    }

    @Test
    fun `without a user name the application titles the row and the subtitle doesn't repeat it`() {
        assertEquals("ssh:work" to "sk-ssh-ed25519", residentKeyLines(null, "ssh:work", "sk-ssh-ed25519@openssh.com"))
        assertEquals("ssh:work" to "sk-ecdsa-sha2-nistp256", residentKeyLines(" ", "ssh:work", "sk-ecdsa-sha2-nistp256@openssh.com"))
    }

    @Test
    fun `a named application beside a user name is kept`() {
        assertEquals("alice" to "ssh:work · sk-ssh-ed25519", residentKeyLines("alice", "ssh:work", "sk-ssh-ed25519@openssh.com"))
    }
}
