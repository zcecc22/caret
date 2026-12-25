package xyz.frentzel.caret.feature.keys

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.ssh.HardwareKeyLevel
import xyz.frentzel.caret.ssh.HardwareKeyState

class KeyLabelsTest {
    private fun hardwareKey(alias: String?) = CredentialEntity(
        type = "HARDWARE_KEY",
        label = "phone",
        keystoreAlias = alias,
        secretIv = null,
        secretCiphertext = null,
        passphraseIv = null,
        passphraseCiphertext = null,
        publicKeyText = "ecdsa-sha2-nistp256 AAAA phone",
        createdAt = 0,
    )

    @Test
    fun hardwareKeyShowsItsSecurityLevel() {
        assertEquals("ECDSA · StrongBox", keyDescription(hardwareKey("a"), hardware = mapOf("a" to HardwareKeyState(HardwareKeyLevel.STRONGBOX))))
        assertEquals("ECDSA · Secure Hardware", keyDescription(hardwareKey("a"), hardware = mapOf("a" to HardwareKeyState(HardwareKeyLevel.SECURE_HARDWARE))))
    }

    @Test
    fun hardwareKeyWithoutAnAliasIsMissing() {
        assertEquals("ECDSA · Missing", keyDescription(hardwareKey(null)))
    }

    @Test
    fun hardwareKeyWithAnUnreadableEntryIsMissing() {
        assertEquals("ECDSA · Missing", keyDescription(hardwareKey("a"), hardware = mapOf("a" to null)))
    }

    @Test
    fun hardwareKeyNotYetReadShowsOnlyTheAlgorithm() {
        assertEquals("ECDSA", keyDescription(hardwareKey("a")))
    }
}
